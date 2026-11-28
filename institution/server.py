"""Institution simulation with local PostgreSQL storage. No official integrations."""
import argparse
import errno
import threading
try:
    from .moderation import Moderation, ModerationError
except ImportError:
    from moderation import Moderation, ModerationError
try:
    from .database import connect, database_url
except ImportError:
    from database import connect, database_url
import base64
import hashlib
import hmac
import ipaddress
import json
import math
import os
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from datetime import datetime, timezone
from uuid import uuid4

CATEGORIES = ["Bache / Vía en mal estado", "Falla de alumbrado público", "Basura / Escombros acumulados", "Fuga de agua / Alcantarillado", "Árbol / Rama con riesgo de caída", "Semáforo o señalización averiada", "Cableado / Poste con riesgo eléctrico", "Otro tipo de incidencia urbana"]
CATEGORIES += ['Baches y daños en la calzada', 'Aceras dañadas', 'Alumbrado público averiado', 'Basura acumulada', 'Contenedores dañados o desbordados', 'Fugas de agua', 'Alcantarillas obstruidas o sin tapa', 'Inundaciones', 'Deslizamientos o derrumbes', 'Árboles caídos o ramas peligrosas', 'Cables caídos o postes dañados', 'Señalización vial dañada', 'Semáforos averiados', 'Obstáculos en vías o aceras', 'Daños en parques o mobiliario público', 'Vertidos o contaminación', 'Otros']
RISK_INSTITUTION_ID = 'riesgos-demo'
INSTITUTIONS = [
    {"id": "obras-demo", "name": "Obras Urbanas — DEMOSTRACIÓN", "categories": [CATEGORIES[i] for i in (0, 1, 5, 6, 7)] + CATEGORIES[8:]},
    {"id": "ambiente-demo", "name": "Ambiente y Agua — DEMOSTRACIÓN", "categories": [CATEGORIES[i] for i in (2, 3, 4, 7)] + CATEGORIES[8:]},
    {"id": RISK_INSTITUTION_ID, "name": "Gestión de Riesgos — DEMOSTRACIÓN", "categories": [
        'Inundaciones', 'Deslizamientos o derrumbes', 'Árboles caídos o ramas peligrosas',
        'Cables caídos o postes dañados', 'Obstáculos en vías o aceras',
        'Árbol / Rama con riesgo de caída', 'Cableado / Poste con riesgo eléctrico',
    ]},
]
MAX_BODY = 30 * 1024 * 1024

class ApiError(Exception):
    # Guarda el estado HTTP y el mensaje público de un error de la API institucional.
    def __init__(self, status, message):
        self.status, self.message = status, message

class Repository:
    # Inicializa el registro de recepciones y su restricción de unicidad por reporte y entidad.
    def __init__(self, path):
        self.path = str(path)
        with self.connect() as db:
            db.execute('''CREATE TABLE IF NOT EXISTS received (
                receipt TEXT PRIMARY KEY, received_at TEXT NOT NULL,
                report_id TEXT NOT NULL, institution TEXT NOT NULL,
                payload TEXT NOT NULL, digest TEXT NOT NULL,
                UNIQUE(report_id, institution))''')
    # Abre una conexión al almacenamiento de recepciones institucionales.
    def connect(self):
        return connect(self.path)
    # Valida el reporte y su destino y guarda o recupera el comprobante de recepción.
    def receive(self, data, key):
        required = ('report_id', 'category', 'description', 'location', 'created_at', 'photo', 'institution')
        if not isinstance(data, dict) or any(k not in data for k in required):
            raise ApiError(400, 'Faltan campos obligatorios')
        if set(data) != set(required):
            raise ApiError(400, 'Campos no permitidos; no envíe datos personales')
        for k in ('report_id', 'category', 'description', 'created_at', 'institution'):
            if not isinstance(data[k], str) or not data[k].strip() or len(data[k]) > 5000:
                raise ApiError(400, 'Campo inválido: ' + k)
        if len(data['report_id']) > 100:
            raise ApiError(400, 'Identificador demasiado largo')
        institution = next((i for i in INSTITUTIONS if i['id'] == data['institution']), None)
        if not institution or data['category'] not in institution['categories']:
            raise ApiError(400, 'Institución o categoría incompatible')
        if key != data['report_id'] + ':' + data['institution']:
            raise ApiError(400, 'Clave de idempotencia inválida')
        loc = data['location']
        if not isinstance(loc, dict) or set(loc) != {'latitude', 'longitude'}:
            raise ApiError(400, 'Ubicación inválida')
        for k, limit in [('latitude', 90), ('longitude', 180)]:
            v = loc[k]
            if type(v) not in (float, int) or not math.isfinite(v) or not -limit <= v <= limit:
                raise ApiError(400, 'Coordenadas inválidas')
        try:
            stamp = datetime.fromisoformat(data['created_at'].replace('Z', '+00:00'))
            if stamp.tzinfo is None:
                raise ValueError()
            photo = data['photo']
            if not isinstance(photo, str) or not photo.startswith('data:image/jpeg;base64,'):
                raise ValueError()
            raw = base64.b64decode(photo.split(',', 1)[1], validate=True)
            if not 4 <= len(raw) <= 20 * 1024 * 1024 or not raw.startswith(b'\xff\xd8') or not raw.endswith(b'\xff\xd9'):
                raise ValueError()
        except (ValueError, TypeError, AttributeError):
            raise ApiError(400, 'Fecha o fotografía JPEG inválida')
        payload = json.dumps(data, sort_keys=True, ensure_ascii=False, separators=(',', ':'))
        digest = hashlib.sha256(payload.encode()).hexdigest()
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            old = db.execute('SELECT receipt,received_at,digest FROM received WHERE report_id=? AND institution=?', (data['report_id'], data['institution'])).fetchone()
            if old:
                if not hmac.compare_digest(old[2], digest):
                    raise ApiError(409, 'La clave ya fue usada con otro contenido')
                return {'receipt_id': old[0], 'received_at': old[1]}, False
            if data['institution'] == RISK_INSTITUTION_ID:
                approved = db.execute('''SELECT 1 FROM moderation_reports r JOIN decisions d ON d.report_id=r.id
                    WHERE r.id=? AND r.category=? AND d.state='APROBADO'
                    ''',
                    (data['report_id'], data['category'])).fetchone()
                if not approved:
                    raise ApiError(409, 'Gestión de Riesgos solo recibe reportes aprobados con la categoría registrada')
            receipt, at = str(uuid4()), datetime.now(timezone.utc).isoformat()
            db.execute('INSERT INTO received VALUES (?,?,?,?,?,?)', (receipt, at, data['report_id'], data['institution'], payload, digest))
            return {'receipt_id': receipt, 'received_at': at}, True
    # Lista las recepciones recientes de la entidad y omite la evidencia del resumen.
    def list(self, institution):
        with self.connect() as db:
            rows = db.execute('SELECT receipt,received_at,payload FROM received WHERE institution=? ORDER BY received_at DESC LIMIT 500', (institution,)).fetchall()
        return [dict(receipt_id=r[0], received_at=r[1], **{k:v for k,v in json.loads(r[2]).items() if k != 'photo'}) for r in rows]
    # Obtiene la recepción, con su evidencia, si el comprobante pertenece a la entidad autenticada.
    def detail(self, receipt, institution):
        with self.connect() as db:
            row = db.execute('SELECT received_at,payload FROM received WHERE receipt=? AND institution=?', (receipt, institution)).fetchone()
        if not row:
            raise ApiError(404, 'Recepción no encontrada')
        return dict(receipt_id=receipt, received_at=row[0], **json.loads(row[1]))


def handler(repository, integration_token, portal_tokens):
    """Construye rutas de recepción y moderación con autoridades independientes."""
    moderation = Moderation(repository.path)
    trusted_proxy = os.environ.get('GEOREPORT_TRUSTED_PROXY')
    class Handler(BaseHTTPRequestHandler):
        # Desactiva el registro de solicitudes para proteger las credenciales y la evidencia.
        def log_message(self, *_):
            pass # Do not log credentials or citizen evidence.
        # Envía una respuesta HTTP JSON o un recurso estático con las cabeceras correspondientes.
        def reply(self, status, value, content_type='application/json; charset=utf-8'):
            raw = json.dumps(value, ensure_ascii=False).encode() if content_type.startswith('application/json') else value
            self.send_response(status)
            self.send_header('Content-Type', content_type)
            self.send_header('Content-Length', str(len(raw)))
            self.send_header('Cache-Control', 'no-store')
            self.send_header('Referrer-Policy', 'no-referrer')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.send_header('Content-Security-Policy', "default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none'")
            self.end_headers()
            self.wfile.write(raw)
        # Resuelve la dirección del cliente usando una cabecera reenviada solo si el proxy está autorizado.
        def client_ip(self):
            peer = self.client_address[0]
            forwarded = self.headers.get('X-Real-IP')
            if peer == trusted_proxy and forwarded:
                try:
                    return str(ipaddress.ip_address(forwarded))
                except ValueError:
                    pass
            return peer
        # Autoriza la cuenta administrativa o la credencial institucional y devuelve el alcance correspondiente.
        def auth(self):
            token = self.headers.get('Authorization', '').removeprefix('Bearer ')
            if hmac.compare_digest(token, integration_token):
                return 'integration', None
            for institution, secret in portal_tokens.items():
                if hmac.compare_digest(token, secret):
                    return 'institution', institution
            try:
                actor = moderation.authenticate(token)
                moderation.admin(actor)
                return 'integration', None
            except ModerationError:
                pass
            raise ApiError(401, 'Acceso de demostración requerido')
        def moderation_request(self, post=False):
            """Autentica cada operación y limita los campos antes de entrar en la transacción."""
            actor = moderation.authenticate(self.headers.get('Authorization', '').removeprefix('Bearer '))
            parts = self.path.strip('/').split('/')
            data = None
            if post:
                length = int(self.headers.get('Content-Length', '0'))
                limit = MAX_BODY if self.path == '/moderation/reports' else 16384
                if not 0 < length <= limit:
                    raise ModerationError(413, 'Petición demasiado grande')
                self.connection.settimeout(20)
                data = json.loads(self.rfile.read(length))
                if not isinstance(data, dict):
                    raise ModerationError(400, 'Se requiere un objeto JSON')
            if self.path == '/moderation/inbox' and not post:
                return self.reply(200, moderation.inbox(actor))
            if len(parts) == 4 and parts[:2] == ['moderation', 'inbox'] and parts[3] == 'read' and post and data == {}:
                return self.reply(200, moderation.read_notification(actor, parts[2]))
            if self.path == '/moderation/profile':
                return self.reply(200, moderation.update_profile(actor, data) if post else moderation.profile(actor))
            if self.path == '/moderation/session' and not post:
                return self.reply(200, actor)
            if self.path == '/moderation/logout' and post:
                moderation.logout(self.headers.get('Authorization', '').removeprefix('Bearer '))
                return self.reply(200, {'ok': True})
            if self.path == '/moderation/import' and post:
                return self.reply(200, moderation.import_report(actor, data, CATEGORIES))
            if self.path == '/moderation/reports':
                return self.reply(200, moderation.sync(actor, data, CATEGORIES) if post else moderation.history(actor))
            if len(parts) == 3 and parts[:2] == ['moderation', 'reports'] and not post:
                return self.reply(200, moderation.status(actor, parts[2]))
            if len(parts) == 4 and parts[:2] == ['moderation', 'reports'] and parts[3] == 'photo' and not post:
                return self.reply(200, moderation.report_photo(actor, parts[2]), 'application/octet-stream')
            if len(parts) == 4 and parts[:2] == ['moderation', 'reports'] and post:
                if parts[3] == 'decision':
                    return self.reply(200, moderation.decide(actor, parts[2], data))
                if parts[3] == 'retry' and data == {}:
                    return self.reply(200, moderation.retry(actor, parts[2]))
            raise ModerationError(404, 'Ruta no encontrada')

        def do_GET(self):
            """Consulta rutas públicas o autenticadas según la autoridad correspondiente."""
            try:
                if self.path.startswith("/moderation/"):
                    return self.moderation_request()
                if self.path in ('/gestion-de-riesgos', '/gestion-de-riesgos/'):
                    page = Path(__file__).parent / 'risk_portal' / 'index.html'
                    return self.reply(200, page.read_bytes(), 'text/html; charset=utf-8')
                if self.path == '/gestion-de-riesgos/portal.css':
                    stylesheet = Path(__file__).parent / 'risk_portal' / 'portal.css'
                    return self.reply(200, stylesheet.read_bytes(), 'text/css; charset=utf-8')
                pages = {'/': ('index.html', 'text/html'), '/portal.js': ('portal.js', 'text/javascript'),
                         '/style.css': ('style.css', 'text/css'), '/restablecer-clave': ('reset-password.html', 'text/html'),
                         '/restablecer-clave.js': ('reset-password.js', 'text/javascript')}
                if self.path in pages:
                    name, kind = pages[self.path]
                    return self.reply(200, (Path(__file__).parent / 'portal' / name).read_bytes(), kind + '; charset=utf-8')
                role, scope = self.auth()
                if self.path == '/institutions':
                    available = [i for i in INSTITUTIONS if i['id'] in portal_tokens
                                 and (role == 'integration' or i['id'] == scope)]
                    return self.reply(200, available)
                if role != 'institution':
                    raise ApiError(403, 'Use una cuenta de institución para consultar evidencias')
                if self.path == '/reports':
                    return self.reply(200, repository.list(scope))
                if self.path.startswith('/reports/'):
                    return self.reply(200, repository.detail(self.path.split('/')[-1], scope))
                raise ApiError(404, 'Ruta no encontrada')
            except (BrokenPipeError, ConnectionResetError):
                pass # Client may retry after a committed reception.
            except (ApiError, ModerationError) as e:
                self.reply(e.status, {'error': e.message})
            except Exception:
                self.reply(500, {'error': 'Error de almacenamiento; reintente'})
        def do_POST(self):
            """Recibe reportes o decisiones sin mezclar credenciales de integración y de cuentas."""
            try:
                if self.path in ('/moderation/login', '/moderation/register',
                                 '/moderation/password/forgot', '/moderation/password/reset'):
                    if (self.path.startswith('/moderation/password/') and
                            self.headers.get('Content-Type', '').split(';', 1)[0].strip().lower() != 'application/json'):
                        raise ModerationError(415, 'Se requiere JSON')
                    length = int(self.headers.get('Content-Length', '0'))
                    if not 0 < length <= 16384:
                        raise ModerationError(413, 'Petición demasiado grande')
                    self.connection.settimeout(20)
                    data = json.loads(self.rfile.read(length))
                    if self.path == '/moderation/register':
                        return self.reply(201, moderation.register(data))
                    if self.path == '/moderation/password/forgot':
                        return self.reply(202, moderation.request_password_reset(data, self.client_ip()))
                    if self.path == '/moderation/password/reset':
                        return self.reply(200, moderation.reset_password(data))
                    return self.reply(200, moderation.login(data))
                if self.path.startswith("/moderation/"):
                    return self.moderation_request(post=True)
                role, _ = self.auth()
                if role != 'integration':
                    raise ApiError(403, 'Solo la integración puede enviar')
                if self.path != '/reports':
                    raise ApiError(404, 'Ruta no encontrada')
                length = int(self.headers.get('Content-Length', '0'))
                if not 0 < length <= MAX_BODY:
                    raise ApiError(413, 'Tamaño de petición inválido')
                if self.headers.get('Content-Type', '').split(';')[0] != 'application/json':
                    raise ApiError(415, 'Se requiere JSON')
                self.connection.settimeout(20)
                data = json.loads(self.rfile.read(length))
                if isinstance(data, dict) and data.get('institution') == RISK_INSTITUTION_ID and RISK_INSTITUTION_ID not in portal_tokens:
                    raise ApiError(409, 'El portal de Gestión de Riesgos está deshabilitado')
                receipt, created = repository.receive(data, self.headers.get('Idempotency-Key'))
                self.reply(201 if created else 200, receipt)
            except (BrokenPipeError, ConnectionResetError):
                pass # Client may retry after a committed reception.
            except (ApiError, ModerationError) as e:
                self.reply(e.status, {'error': e.message})
            except (ValueError, UnicodeError):
                self.reply(400, {'error': 'JSON inválido'})
            except Exception:
                self.reply(500, {'error': 'No se pudo confirmar; reintente con la misma clave'})
    return Handler


def main(*, on_listening=None):
    """Inicia HTTP y el procesador durable de notificaciones en segundo plano."""
    parser = argparse.ArgumentParser()
    parser.add_argument('--host', default='127.0.0.1')
    parser.add_argument('--port', type=int, default=8080)
    parser.add_argument('--database', default=database_url())
    args = parser.parse_args()
    token = os.environ.get('GEOREPORT_INTEGRATION_TOKEN', '')
    portals = json.loads(os.environ.get('GEOREPORT_PORTAL_TOKENS', '{}'))
    valid_ids = {i['id'] for i in INSTITUTIONS}
    if len(token) < 24 or not portals or not set(portals) <= valid_ids or any(not isinstance(v, str) or len(v) < 24 for v in portals.values()) or len(set([token, *portals.values()])) != len(portals) + 1:
        parser.error('Configure tokens distintos de al menos 24 caracteres; consulte docs/DEMO.md')
    http_handler = handler(Repository(args.database), token, portals)
    try:
        server = ThreadingHTTPServer((args.host, args.port), http_handler)
    except OSError as error:
        if error.errno != errno.EADDRINUSE:
            raise
        parser.exit(1, f'El puerto {args.port} ya está en uso. Si GeoREport está abierto, '
                    'detén la instancia anterior con Ctrl+C en su terminal y vuelve a ejecutar el comando.\n')
    stop = threading.Event()
    worker = threading.Thread(target=Moderation(args.database).run, args=(stop,), daemon=True)
    try:
        print(f'Institución simulada — demostración académica: http://{args.host}:{server.server_port}', flush=True)
        if on_listening is not None:
            on_listening(server.server_address)
        worker.start()
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()
        server.server_close()
        if worker.ident is not None:
            worker.join(timeout=35)

if __name__ == '__main__':
    main()
