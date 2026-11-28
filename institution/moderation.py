"""Moderación autenticada y bandeja transaccional; ninguna credencial se distribuye en el APK."""
import argparse
import base64
import hashlib
import hmac
import html
import json
import math
import os
import re
import secrets
import smtplib
import ssl
import time
import urllib.request
import urllib.error
from datetime import datetime, timezone
from email.message import EmailMessage
from uuid import uuid4

MAX_PHOTO_BYTES = 20 * 1024 * 1024
RESET_LIFETIME = 10 * 60
RESET_MAX_ATTEMPTS = 5
RESET_REQUEST_MESSAGE = 'Si existe una cuenta con ese correo, recibirás un código para restablecer tu contraseña.'
INVALID_RESET_MESSAGE = 'El código es incorrecto, venció o agotó sus intentos. Revisa el correo o solicita otro código.'
INVALID_RESET_LINK = 'El enlace es inválido o ha vencido. Solicita un código desde GeoREport.'


class ModerationError(Exception):
    """Transporta errores públicos sin incluir secretos del proveedor."""
    def __init__(self, status, message):
        """Conserva el código HTTP y el mensaje apto para el cliente."""
        self.status, self.message = status, message


try:
    from .database import connect, database_url
except ImportError:
    from database import connect, database_url


def valid_email(value):
    """Rechaza destinatarios vacíos, múltiples y caracteres de cabecera."""
    return isinstance(value, str) and len(value) <= 254 and re.fullmatch(r"[^\s@<>;,]+@[^\s@<>;,]+\.[^\s@<>;,]+", value) is not None


class Moderation:
    """Mantiene cuentas, reportes, decisiones y notificaciones en almacenamiento transaccional."""
    def __init__(self, path):
        """Crea tablas aditivas sin modificar ni borrar recepciones anteriores."""
        self.path = str(path)
        with self.connect() as db:
            db.executescript('''
                CREATE TABLE IF NOT EXISTS accounts (
                    id TEXT PRIMARY KEY, email TEXT, role TEXT NOT NULL,
                    token_hash TEXT UNIQUE NOT NULL);
                CREATE TABLE IF NOT EXISTS moderation_reports (
                    id TEXT PRIMARY KEY, author TEXT NOT NULL REFERENCES accounts(id),
                    category TEXT NOT NULL, created_at INTEGER NOT NULL,
                    state TEXT NOT NULL DEFAULT 'EN_VALIDACION');
                CREATE INDEX IF NOT EXISTS moderation_reports_author ON moderation_reports(author);
                CREATE TABLE IF NOT EXISTS report_details (
                    report_id TEXT PRIMARY KEY REFERENCES moderation_reports(id),
                    ticket INTEGER NOT NULL, description TEXT NOT NULL, location TEXT NOT NULL,
                    latitude REAL, longitude REAL, location_confirmed INTEGER NOT NULL,
                    photo BYTEA);
                CREATE TABLE IF NOT EXISTS decisions (
                    id TEXT PRIMARY KEY, report_id TEXT UNIQUE NOT NULL REFERENCES moderation_reports(id),
                    state TEXT NOT NULL, reason TEXT NOT NULL, decided_at TEXT NOT NULL,
                    admin_id TEXT NOT NULL REFERENCES accounts(id));
                CREATE TABLE IF NOT EXISTS notifications (
                    event_id TEXT PRIMARY KEY REFERENCES decisions(id),
                    status TEXT NOT NULL DEFAULT 'pendiente', payload TEXT,
                    provider_id TEXT, error TEXT, attempts INTEGER NOT NULL DEFAULT 0,
                    next_at REAL NOT NULL DEFAULT 0, first_attempt REAL,
                    lease_until REAL NOT NULL DEFAULT 0, lease TEXT);
                CREATE UNIQUE INDEX IF NOT EXISTS account_email ON accounts(lower(email)) WHERE email != '';
                CREATE TABLE IF NOT EXISTS notification_reads (
                    event_id TEXT PRIMARY KEY REFERENCES decisions(id), read_at TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS passwords (
                    account TEXT PRIMARY KEY REFERENCES accounts(id), salt TEXT NOT NULL, digest TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS account_profiles (
                    account TEXT PRIMARY KEY REFERENCES accounts(id),
                    name TEXT NOT NULL, phone TEXT NOT NULL);
                CREATE TABLE IF NOT EXISTS sessions (
                    token_hash TEXT PRIMARY KEY, account TEXT NOT NULL REFERENCES accounts(id), expires REAL NOT NULL);
                CREATE TABLE IF NOT EXISTS password_resets (
                    id TEXT PRIMARY KEY, account TEXT REFERENCES accounts(id), token_hash TEXT UNIQUE,
                    email_key TEXT NOT NULL, ip_key TEXT NOT NULL, created_at REAL NOT NULL,
                    expires REAL NOT NULL, next_at REAL, attempts INTEGER NOT NULL DEFAULT 0);
                CREATE INDEX IF NOT EXISTS password_resets_email ON password_resets(email_key, created_at);
                CREATE INDEX IF NOT EXISTS password_resets_ip ON password_resets(ip_key, created_at);
                CREATE INDEX IF NOT EXISTS password_resets_expiry ON password_resets(expires);
                CREATE TABLE IF NOT EXISTS password_reset_codes (
                    request_id TEXT PRIMARY KEY REFERENCES password_resets(id) ON DELETE CASCADE,
                    failed_attempts INTEGER NOT NULL DEFAULT 0);
            ''')

    def connect(self):
        """Abre una conexión independiente por transacción con claves foráneas activas."""
        return connect(self.path, named_rows=True)

    def authenticate(self, token):
        """Resuelve identidad y rol exclusivamente desde una credencial de servidor."""
        digest = hashlib.sha256(token.encode()).hexdigest()
        with self.connect() as db:
            row = db.execute('SELECT id,email,role FROM accounts WHERE token_hash=?', (digest,)).fetchone()
            if not row:
                row = db.execute('''SELECT a.id,a.email,a.role FROM accounts a JOIN sessions s ON s.account=a.id
                    WHERE s.token_hash=? AND s.expires>?''', (digest, time.time())).fetchone()
        if not row:
            raise ModerationError(401, 'Credencial de servidor inválida')
        return dict(row)

    # Valida que el formulario solo cambie el nombre y el celular, y normaliza los valores.
    @staticmethod
    def profile_fields(data):
        if not isinstance(data, dict) or set(data) != {'name', 'phone'}:
            raise ModerationError(400, 'Solo se pueden cambiar nombre y celular')
        name, phone = data['name'], data['phone']
        if not isinstance(name, str) or not 1 <= len(name.strip()) <= 150:
            raise ModerationError(400, 'Escribe un nombre de hasta 150 caracteres')
        if not isinstance(phone, str) or len(phone) > 30 or sum(c.isdigit() for c in phone) < 7:
            raise ModerationError(400, 'Ingresa un celular válido (mínimo 7 dígitos)')
        return name.strip(), phone.strip()

    # Crea en una transacción la cuenta ciudadana, su perfil y su verificador de contraseña.
    def register(self, data):
        if not isinstance(data, dict) or set(data) != {'name', 'phone', 'email', 'password'}:
            raise ModerationError(400, 'Datos de registro inválidos')
        name, phone = self.profile_fields({k: data[k] for k in ('name', 'phone')})
        if not isinstance(data['email'], str) or not valid_email(data['email'].strip()):
            raise ModerationError(400, 'Correo inválido')
        if not isinstance(data['password'], str) or not 6 <= len(data['password']) <= 1024:
            raise ModerationError(400, 'La contraseña debe tener entre 6 y 1024 caracteres')
        email = data['email'].strip().lower()
        salt = secrets.token_hex(16)
        digest = self.password_digest(data['password'], salt)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            if db.execute('SELECT id FROM accounts WHERE lower(email)=?', (email,)).fetchone():
                raise ModerationError(409, 'Ya existe una cuenta con este correo. Inicia sesión')
            account = str(uuid4())
            db.execute('INSERT INTO accounts VALUES (?,?,?,?)',
                       (account, email, 'CIUDADANO', hashlib.sha256(secrets.token_bytes(32)).hexdigest()))
            db.execute('INSERT INTO passwords VALUES (?,?,?)', (account, salt, digest))
            db.execute('INSERT INTO account_profiles VALUES (?,?,?)', (account, name, phone))
        return {'email': email, 'role': 'CIUDADANO', 'name': name, 'phone': phone}

    # Deriva el verificador de contraseña con PBKDF2 y el valor aleatorio asociado a la cuenta.
    @staticmethod
    def password_digest(password, salt):
        digest = hashlib.pbkdf2_hmac('sha256', password.encode(), bytes.fromhex(salt), 600000).hex()
        return 'pbkdf2_sha256$600000$' + digest

    # Obtiene el secreto configurado para la recuperación de contraseña.
    @staticmethod
    def reset_secret():
        secret = os.environ.get('GEOREPORT_RESET_SECRET', '')
        if len(secret) >= 32:
            return secret.encode()
        raise ModerationError(503, 'La recuperación de contraseña no está disponible. Inténtalo más tarde.')

    # Calcula un sello de recuperación separado por propósito para el valor indicado.
    @staticmethod
    def reset_key(secret, purpose, value):
        return hmac.new(secret, f'{purpose}:{value}'.encode(), hashlib.sha256).hexdigest()

    # Genera el código numérico de ocho dígitos correspondiente a una solicitud.
    def recovery_code(self, secret, request_id):
        return f"{int(self.reset_key(secret, 'recovery-code', request_id), 16) % 100_000_000:08d}"

    # Valida y normaliza el correo de una solicitud de recuperación.
    @staticmethod
    def recovery_email(email):
        if not isinstance(email, str) or not valid_email(email.strip().lower()):
            raise ModerationError(400, 'Correo inválido')
        return email.strip().lower()

    # Registra una solicitud con límites de frecuencia y programa el correo cuando corresponde.
    def request_password_reset(self, data, client_ip):
        email = self.recovery_email(data['email'] if isinstance(data, dict) and set(data) == {'email'} else None)
        secret = self.reset_secret()
        if not self.mail_configured():
            raise ModerationError(503, 'La recuperación de contraseña no está disponible. Inténtalo más tarde.')
        email_key = self.reset_key(secret, 'email', email)
        ip_key = self.reset_key(secret, 'ip', client_ip)
        request_id = secrets.token_hex(32)
        code = self.recovery_code(secret, request_id)
        token_hash = self.reset_key(secret, 'recovery-verifier', f'{request_id}:{code}')
        now = time.time()
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            db.execute('DELETE FROM password_resets WHERE expires<=? AND created_at<=?', (now, now-900))
            recent_email = db.execute('SELECT 1 FROM password_resets WHERE email_key=? AND created_at>? LIMIT 1',
                                      (email_key, now-60)).fetchone()
            recent_ip = db.execute('SELECT COUNT(*) FROM password_resets WHERE ip_key=? AND created_at>?',
                                   (ip_key, now-900)).fetchone()[0]
            if not recent_email and recent_ip < 10:
                account = db.execute('''SELECT a.id FROM accounts a JOIN passwords p ON p.account=a.id
                    WHERE lower(a.email)=?''', (email,)).fetchone()
                db.execute('''UPDATE password_resets SET token_hash=NULL,next_at=NULL WHERE email_key=? AND token_hash IS NOT NULL
                    AND id IN (SELECT request_id FROM password_reset_codes)''', (email_key,))
                db.execute('''INSERT INTO password_resets(id,account,token_hash,email_key,ip_key,created_at,expires,next_at)
                    VALUES (?,?,?,?,?,?,?,?)''', (request_id, account['id'] if account else None,
                    token_hash, email_key, ip_key, now, now + RESET_LIFETIME, now))
                db.execute('INSERT INTO password_reset_codes(request_id) VALUES (?)', (request_id,))
        return {'message': RESET_REQUEST_MESSAGE}

    # Valida el código, registra los intentos fallidos y guarda la nueva contraseña si sigue vigente.
    def reset_password_with_code(self, data):
        email = self.recovery_email(data['email'])
        code, password = data['code'], data['password']
        if not isinstance(code, str) or not re.fullmatch('[0-9]{8}', code):
            raise ModerationError(400, INVALID_RESET_MESSAGE)
        self.validate_new_password(password)
        secret = self.reset_secret()
        email_key = self.reset_key(secret, 'email', email)
        lookup = '''SELECT r.id,r.account,r.token_hash FROM password_resets r
            JOIN password_reset_codes c ON c.request_id=r.id JOIN passwords p ON p.account=r.account
            WHERE r.email_key=? AND r.expires>? AND r.token_hash IS NOT NULL AND c.failed_attempts<?'''
        request_id = None
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute(lookup, (email_key, time.time(), RESET_MAX_ATTEMPTS)).fetchone()
            if row:
                verifier = self.reset_key(secret, 'recovery-verifier', f"{row['id']}:{code}")
                if hmac.compare_digest(row['token_hash'], verifier):
                    request_id = row['id']
                else:
                    db.execute('UPDATE password_reset_codes SET failed_attempts=failed_attempts+1 WHERE request_id=?', (row['id'],))
        if request_id is None:
            raise ModerationError(400, INVALID_RESET_MESSAGE)
        salt = secrets.token_hex(16)
        digest = self.password_digest(password, salt)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute(lookup, (email_key, time.time(), RESET_MAX_ATTEMPTS)).fetchone()
            if not row or row['id'] != request_id:
                raise ModerationError(400, INVALID_RESET_MESSAGE)
            self.save_reset_password(db, row['account'], salt, digest)
        return {'ok': True}

    # Comprueba el tipo y la longitud permitida de la nueva contraseña.
    @staticmethod
    def validate_new_password(password):
        if not isinstance(password, str) or not 6 <= len(password) <= 1024:
            raise ModerationError(400, 'La contraseña debe tener entre 6 y 1024 caracteres')

    # Actualiza la contraseña e invalida las sesiones y solicitudes previas de la cuenta.
    @staticmethod
    def save_reset_password(db, account, salt, digest):
        db.execute('UPDATE passwords SET salt=?,digest=? WHERE account=?', (salt, digest, account))
        db.execute('DELETE FROM sessions WHERE account=?', (account,))
        db.execute('UPDATE password_resets SET token_hash=NULL,next_at=NULL WHERE account=?', (account,))

    # Completa la recuperación mediante un código vigente o un enlace antiguo compatible.
    def reset_password(self, data):
        if isinstance(data, dict) and set(data) == {'email', 'code', 'password'}:
            return self.reset_password_with_code(data)
        # Los enlaces enviados antes de la actualización conservan su vigencia original.
        if not isinstance(data, dict) or set(data) != {'token', 'password'}:
            raise ModerationError(400, INVALID_RESET_LINK)
        token, password = data['token'], data['password']
        if not isinstance(token, str) or not re.fullmatch(r'[0-9a-f]{64}', token):
            raise ModerationError(400, INVALID_RESET_LINK)
        self.validate_new_password(password)
        token_hash = hashlib.sha256(token.encode()).hexdigest()
        lookup = '''SELECT r.account FROM password_resets r JOIN passwords p ON p.account=r.account
                    WHERE r.token_hash=? AND r.expires>?
                    AND NOT EXISTS (SELECT 1 FROM password_reset_codes c WHERE c.request_id=r.id)'''
        with self.connect() as db:
            if not db.execute(lookup, (token_hash, time.time())).fetchone():
                raise ModerationError(400, INVALID_RESET_LINK)
        salt = secrets.token_hex(16)
        digest = self.password_digest(password, salt)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute(lookup, (token_hash, time.time())).fetchone()
            if not row:
                raise ModerationError(400, INVALID_RESET_LINK)
            self.save_reset_password(db, row['account'], salt, digest)
        return {'ok': True}

    # Procesa un correo de recuperación pendiente y reprograma el envío ante un fallo temporal.
    def process_password_reset(self):
        if not self.mail_configured():
            return False
        try:
            secret = self.reset_secret()
        except ModerationError:
            return False
        now = time.time()
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute('''SELECT r.*,a.email FROM password_resets r JOIN password_reset_codes c ON c.request_id=r.id
                LEFT JOIN accounts a ON a.id=r.account
                WHERE r.expires>? AND r.next_at<=? ORDER BY r.next_at,r.id LIMIT 1''', (now, now)).fetchone()
            if not row:
                return False
            code = self.recovery_code(secret, row['id'])
            verifier = self.reset_key(secret, 'recovery-verifier', f"{row['id']}:{code}")
            if (not valid_email(row['email']) or self.reset_key(secret, 'email', row['email'].lower()) != row['email_key']
                    or verifier != row['token_hash']):
                db.execute('UPDATE password_resets SET token_hash=NULL,next_at=NULL WHERE id=?', (row['id'],))
                return True
            attempt = row['attempts'] + 1
            db.execute('UPDATE password_resets SET next_at=?,attempts=? WHERE id=?', (now+120, attempt, row['id']))
        payload = json.dumps({'from': self.sender_email(), 'to': [row['email']],
            'subject': 'GeoREport: restablece tu contraseña',
            'text': (f'Tu código de recuperación de GeoREport es: {code}\n\n'
                     'Escríbelo en la app. Vence 10 minutos después de solicitarlo.\n\n'
                     'Si no solicitaste el cambio, puedes ignorar este mensaje.')})
        next_at = None
        try:
            self.deliver_email(payload, 'georeport-reset/' + row['id'])
        except Exception as error:
            if attempt < 5 and self.retryable_email_error(error):
                next_at = time.time() + 30 * 2**(attempt-1)
        with self.connect() as db:
            db.execute('UPDATE password_resets SET next_at=? WHERE id=? AND attempts=? AND token_hash IS NOT NULL',
                       (next_at, row['id'], attempt))
        return True

    # Consulta el nombre y el celular de la cuenta autenticada junto con su correo y rol.
    def profile(self, actor):
        with self.connect() as db:
            row = db.execute('SELECT name,phone FROM account_profiles WHERE account=?', (actor['id'],)).fetchone()
        return dict(email=actor['email'], role=actor['role'],
                    name=row['name'] if row else '', phone=row['phone'] if row else '')

    # Valida y guarda los campos de perfil de la cuenta autenticada.
    def update_profile(self, actor, data):
        name, phone = self.profile_fields(data)
        with self.connect() as db:
            db.execute('INSERT INTO account_profiles VALUES (?,?,?) ON CONFLICT(account) DO UPDATE SET name=excluded.name,phone=excluded.phone',
                       (actor['id'], name, phone))
        return dict(email=actor['email'], role=actor['role'], name=name, phone=phone)

    def import_password(self, email, role, salt, digest, name=None, phone=None):
        """Importa verificadores locales únicamente desde la consola confiable del operador."""
        email = email.strip().lower()
        if not valid_email(email) or role not in ('CIUDADANO', 'ADMINISTRADOR') or not re.fullmatch(r'[0-9a-f]{32}', salt) or not re.fullmatch(r'[0-9a-f]{64}', digest):
            raise ValueError('Cuenta inválida')
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            old = db.execute('SELECT id,role FROM accounts WHERE lower(email)=?', (email,)).fetchone()
            account = old['id'] if old else str(uuid4())
            if old and old['role'] != role:
                raise ValueError('El rol existente no coincide; revise la cuenta en el servidor')
            if not old:
                db.execute('INSERT INTO accounts VALUES (?,?,?,?)', (account, email, role, hashlib.sha256(secrets.token_bytes(32)).hexdigest()))
            db.execute('INSERT INTO passwords VALUES (?,?,?) ON CONFLICT(account) DO UPDATE SET salt=excluded.salt,digest=excluded.digest', (account, salt, digest))
            db.execute('DELETE FROM sessions WHERE account=?', (account,))
            db.execute('UPDATE password_resets SET token_hash=NULL,next_at=NULL WHERE account=?', (account,))
            if name is not None and phone is not None:
                name, phone = self.profile_fields(dict(name=name, phone=phone))
                db.execute('INSERT INTO account_profiles VALUES (?,?,?) ON CONFLICT(account) DO UPDATE SET name=excluded.name,phone=excluded.phone',
                           (account, name, phone))

    def login(self, data):
        """Autentica la contraseña; el rol proviene exclusivamente de la cuenta provisionada."""
        if not isinstance(data, dict) or set(data) != {'email', 'password'} or not isinstance(data['email'], str) or not isinstance(data['password'], str) or len(data['password']) > 1024:
            raise ModerationError(400, 'Credenciales inválidas')
        with self.connect() as db:
            row = db.execute('''SELECT a.*,p.salt,p.digest FROM accounts a JOIN passwords p ON p.account=a.id
                WHERE lower(a.email)=?''', (data['email'].strip().lower(),)).fetchone()
            salt = row['salt'] if row else '0'*32
            if not row or row['digest'].startswith('pbkdf2_sha256$'):
                actual = self.password_digest(data['password'], salt)
            else:
                digest = hashlib.sha256((salt + data['password']).encode()).digest()
                for _ in range(9999):
                    digest = hashlib.sha256(digest).digest()
                actual = digest.hex()
            if not row or not hmac.compare_digest(actual, row['digest']):
                raise ModerationError(401, 'Correo o contraseña incorrectos')
            db.execute('BEGIN IMMEDIATE')
            current = db.execute('SELECT digest,salt FROM passwords WHERE account=?', (row['id'],)).fetchone()
            if not current or (current['digest'], current['salt']) != (row['digest'], row['salt']):
                raise ModerationError(401, 'Correo o contraseña incorrectos')
            token = secrets.token_urlsafe(32)
            expires = time.time() + 30*24*3600
            db.execute('DELETE FROM sessions WHERE expires<=?', (time.time(),))
            db.execute('INSERT INTO sessions VALUES (?,?,?)', (hashlib.sha256(token.encode()).hexdigest(), row['id'], expires))
            profile = db.execute('SELECT name,phone FROM account_profiles WHERE account=?', (row['id'],)).fetchone()
            return dict(email=row['email'], role=row['role'], token=token, expires_at=int(expires*1000),
                        name=profile['name'] if profile else '', phone=profile['phone'] if profile else '')

    # Elimina del servidor la sesión asociada a la credencial indicada.
    def logout(self, token):
        with self.connect() as db:
            db.execute('DELETE FROM sessions WHERE token_hash=?', (hashlib.sha256(token.encode()).hexdigest(),))

    def import_report(self, actor, data, categories):
        """Permite al administrador migrar metadatos del archivo local conservando al autor."""
        self.admin(actor)
        if not isinstance(data, dict) or set(data) != {'id', 'category', 'created_at', 'email'} or not valid_email(data['email']):
            raise ModerationError(400, 'Metadatos inválidos')
        email = data['email'].strip().lower()
        # Las cuentas de autores históricos no reciben contraseña ni privilegios administrativos.
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            author = db.execute('SELECT id,role FROM accounts WHERE lower(email)=?', (email,)).fetchone()
            if not author:
                account = str(uuid4())
                db.execute('INSERT INTO accounts VALUES (?,?,?,?)', (account, email, 'CIUDADANO', hashlib.sha256(secrets.token_bytes(32)).hexdigest()))
                author = dict(id=account, role='CIUDADANO')
        return self.sync(dict(author), {k:v for k,v in data.items() if k != 'email'}, categories)

    def provision(self, account, email, role):
        """Provisiona o rota credenciales desde la consola confiable del servidor."""
        if role not in ('CIUDADANO', 'ADMINISTRADOR'):
            raise ValueError('Rol inválido')
        token = secrets.token_urlsafe(32)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            db.execute('''UPDATE password_resets SET token_hash=NULL,next_at=NULL WHERE account=?
                AND EXISTS (SELECT 1 FROM accounts WHERE id=? AND COALESCE(lower(email),'')<>?)''',
                (account, account, email.lower()))
            db.execute('''INSERT INTO accounts VALUES (?,?,?,?) ON CONFLICT(id) DO UPDATE SET
                email=excluded.email,role=excluded.role,token_hash=excluded.token_hash''',
                       (account, email, role, hashlib.sha256(token.encode()).hexdigest()))
        return token

    def sync(self, actor, data, categories):
        """Guarda un reporte del ciudadano autenticado y permite completar registros históricos."""
        if actor['role'] != 'CIUDADANO':
            raise ModerationError(403, 'Solo el autor puede sincronizar su reporte')
        metadata = {'id', 'category', 'created_at'}
        fields = ('ticket', 'description', 'location', 'latitude', 'longitude', 'location_confirmed')
        keys = set(data)
        if (keys not in (metadata, metadata.union(fields), metadata.union(fields, {'photo'}))
                or not isinstance(data['id'], str) or not re.fullmatch(r'[A-Za-z0-9_-]{1,100}', data['id'])
                or data['category'] not in categories or type(data['created_at']) is not int
                or not 0 < data['created_at'] < 2**63):
            raise ModerationError(400, 'Reporte inválido')
        details = None if keys == metadata else self.report_details(data, fields)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            old = db.execute('SELECT * FROM moderation_reports WHERE id=?', (data['id'],)).fetchone()
            if old:
                if (old['author'], old['category'], old['created_at']) != (actor['id'], data['category'], data['created_at']):
                    raise ModerationError(409, 'El reporte ya tiene otro autor o contenido')
            else:
                db.execute('INSERT INTO moderation_reports(id,author,category,created_at) VALUES (?,?,?,?)',
                           (data['id'], actor['id'], data['category'], data['created_at']))
            if details is not None:
                previous = db.execute('''SELECT ticket,description,location,latitude,longitude,location_confirmed,photo
                    FROM report_details WHERE report_id=?''', (data['id'],)).fetchone()
                if previous is None:
                    db.execute('INSERT INTO report_details VALUES (?,?,?,?,?,?,?,?)', (data['id'], *details))
                elif tuple(previous)[:6] != details[:6] or (
                        previous['photo'] is not None and details[-1] is not None and bytes(previous['photo']) != details[-1]):
                    raise ModerationError(409, 'El reporte ya tiene otro contenido')
                elif previous['photo'] is None and details[-1] is not None:
                    db.execute('UPDATE report_details SET photo=? WHERE report_id=?', (details[-1], data['id']))
        return {'synced': True}

    # Valida la referencia, el texto, las coordenadas y el tamaño de la evidencia del reporte.
    @staticmethod
    def report_details(data, fields):
        ticket = data['ticket']
        if type(ticket) is not int or not 0 <= ticket < 2**31 or type(data['location_confirmed']) is not bool:
            raise ModerationError(400, 'Referencia o confirmación de ubicación inválida')
        for field in ('description', 'location'):
            if not isinstance(data[field], str) or '\0' in data[field]:
                raise ModerationError(400, 'Texto de reporte inválido')
        for field, limit in (('latitude', 90), ('longitude', 180)):
            value = data[field]
            if value is not None and (type(value) not in (int, float) or not -limit <= value <= limit
                                      or not math.isfinite(value)):
                raise ModerationError(400, 'Coordenadas inválidas')
        photo = None
        if 'photo' in data:
            try:
                photo = base64.b64decode(data['photo'], validate=True)
                if not 0 < len(photo) <= MAX_PHOTO_BYTES:
                    raise ValueError()
            except (TypeError, ValueError):
                raise ModerationError(400, 'Fotografía inválida o mayor a 20 MiB')
        return (*(data[key] for key in fields[:-1]), int(data['location_confirmed']), photo)

    # Lista los reportes autorizados con sus metadatos y decisiones de moderación.
    def history(self, actor):
        query = '''SELECT r.id,r.category,r.created_at,a.email AS user_email,
            p.ticket,p.description,p.location,p.latitude,p.longitude,p.location_confirmed,
            CASE WHEN p.photo IS NULL THEN 0 ELSE 1 END AS has_photo,
            d.id AS decision_id,d.state,d.reason,d.decided_at,d.admin_id
            FROM report_details p JOIN moderation_reports r ON r.id=p.report_id
            JOIN accounts a ON a.id=r.author LEFT JOIN decisions d ON d.report_id=r.id'''
        scope, parameters = ('', ()) if actor['role'] == 'ADMINISTRADOR' else (' WHERE r.author=?', (actor['id'],))
        with self.connect() as db:
            rows = db.execute(query + scope + ' ORDER BY r.created_at DESC, r.id', parameters).fetchall()
        return {'reports': [dict(row) for row in rows]}

    # Devuelve la evidencia original únicamente a su autor o a un administrador.
    def report_photo(self, actor, report_id):
        scope, parameters = ('', (report_id,)) if actor['role'] == 'ADMINISTRADOR' else (
            ' AND r.author=?', (report_id, actor['id']))
        with self.connect() as db:
            row = db.execute('''SELECT p.photo FROM report_details p
                JOIN moderation_reports r ON r.id=p.report_id WHERE r.id=?''' + scope, parameters).fetchone()
        if not row or row['photo'] is None:
            raise ModerationError(404, 'Fotografía no disponible')
        return bytes(row['photo'])

    def admin(self, actor):
        """Exige el rol consultado en la cuenta del servidor."""
        if actor['role'] != 'ADMINISTRADOR':
            raise ModerationError(403, 'Operación exclusiva del administrador')

    def decide(self, actor, report_id, data):
        """Guarda decisión y evento pendiente atómicamente; repetir la decisión devuelve el mismo evento."""
        self.admin(actor)
        if set(data) != {'state', 'reason'} or data['state'] not in ('APROBADO', 'RECHAZADO') or not isinstance(data['reason'], str) or len(data['reason']) > 2000:
            raise ModerationError(400, 'Decisión inválida')
        reason = data['reason'].strip()
        if data['state'] == 'RECHAZADO' and not reason:
            raise ModerationError(400, 'Indica el motivo del rechazo')
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            report = db.execute('SELECT * FROM moderation_reports WHERE id=?', (report_id,)).fetchone()
            if not report:
                raise ModerationError(409, 'El autor debe sincronizar primero el reporte con su cuenta de servidor')
            previous = db.execute('SELECT * FROM decisions WHERE report_id=?', (report_id,)).fetchone()
            if previous:
                if (previous['state'], previous['reason']) != (data['state'], reason):
                    raise ModerationError(409, 'Ya existe una decisión distinta; consulta el estado del servidor')
            else:
                event = str(uuid4())
                db.execute('INSERT INTO decisions VALUES (?,?,?,?,?,?)', (event, report_id, data['state'], reason, datetime.now(timezone.utc).isoformat(), actor['id']))
                db.execute('UPDATE moderation_reports SET state=? WHERE id=?', (data['state'], report_id))
                db.execute('INSERT INTO notifications(event_id) VALUES (?)', (event,))
        return self.status(actor, report_id)

    def status(self, actor, report_id):
        """Expone estado real de la decisión y aceptación del proveedor, nunca entrega al buzón."""
        with self.connect() as db:
            report = db.execute('SELECT * FROM moderation_reports WHERE id=?', (report_id,)).fetchone()
            if not report or (actor['role'] != 'ADMINISTRADOR' and actor['id'] != report['author']):
                raise ModerationError(404, 'Reporte no disponible')
            row = db.execute('''SELECT d.*, n.status AS notification, n.error, n.provider_id
                FROM decisions d JOIN notifications n ON n.event_id=d.id WHERE report_id=?''', (report_id,)).fetchone()
        return dict(row) if row else {'state': report['state'], 'notification': 'sin_decision'}

    # Lista los avisos de aprobación de la cuenta y marca cuáles ya se leyeron.
    def inbox(self, actor):
        with self.connect() as db:
            rows = db.execute("""SELECT d.id, d.report_id, r.category, d.decided_at,
                CASE WHEN n.event_id IS NULL THEN 0 ELSE 1 END AS is_read
                FROM decisions d JOIN moderation_reports r ON r.id=d.report_id
                LEFT JOIN notification_reads n ON n.event_id=d.id
                WHERE r.author=? AND d.state='APROBADO' ORDER BY d.decided_at DESC""",
                (actor['id'],)).fetchall()
        return {'items': [dict(row, is_read=bool(row['is_read']), message='Tu incidencia de ' + row['category'] + ' fue validada por el administrador.') for row in rows]}

    # Registra la lectura de un aviso de aprobación que pertenece a la cuenta autenticada.
    def read_notification(self, actor, event_id):
        with self.connect() as db:
            row = db.execute("""SELECT d.id FROM decisions d JOIN moderation_reports r ON r.id=d.report_id
                WHERE d.id=? AND r.author=? AND d.state='APROBADO'""", (event_id, actor['id'])).fetchone()
            if not row:
                raise ModerationError(404, 'Notificación no disponible')
            db.execute('INSERT OR IGNORE INTO notification_reads VALUES (?,?)',
                       (event_id, datetime.now(timezone.utc).isoformat()))
        return {'ok': True}

    def retry(self, actor, report_id):
        """Reprograma el mismo evento fallido sin crear otra decisión ni cambiar su clave."""
        self.admin(actor)
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute('''SELECT n.* FROM notifications n JOIN decisions d ON d.id=n.event_id
                WHERE d.report_id=?''', (report_id,)).fetchone()
            if not row:
                raise ModerationError(404, 'Sin evento de decisión')
            if row['status'] == 'fallida':
                if row['first_attempt'] and time.time() - row['first_attempt'] >= 23 * 3600:
                    raise ModerationError(409, 'Envío incierto: requiere conciliación con el proveedor; no se reenviará para evitar duplicados')
                db.execute("UPDATE notifications SET status='pendiente',next_at=0,error=NULL WHERE event_id=?", (row['event_id'],))
        return self.status(actor, report_id)

    def process_one(self):
        """Reserva un evento con arrendamiento; congela el mensaje antes del envío y limita reintentos a la ventana segura."""
        now = time.time()
        with self.connect() as db:
            db.execute('BEGIN IMMEDIATE')
            row = db.execute('''SELECT n.*,d.state,d.reason,d.decided_at,d.report_id,r.category,r.created_at,a.email
                FROM notifications n JOIN decisions d ON d.id=n.event_id
                JOIN moderation_reports r ON r.id=d.report_id JOIN accounts a ON a.id=r.author
                WHERE n.status='pendiente' AND n.next_at<=? AND n.lease_until<=? ORDER BY n.next_at LIMIT 1''', (now, now)).fetchone()
            if not row:
                return False
            row = dict(row)
            error = None
            if row['first_attempt'] and now-row['first_attempt'] >= 23*3600:
                error = 'Envío incierto: conciliar con proveedor antes de cualquier reenvío'
            elif not row['payload'] and not valid_email(row['email']):
                error = 'No se pudo notificar: usuario sin correo válido'
            elif not self.mail_configured():
                error = 'Servicio de correo sin configurar'
            if error:
                db.execute("UPDATE notifications SET status='fallida',error=? WHERE event_id=?", (error, row['event_id']))
                return True
            payload = row['payload'] or self.message(row)
            lease = str(uuid4())
            db.execute('''UPDATE notifications SET payload=?,first_attempt=COALESCE(first_attempt,?),
                attempts=attempts+1,lease_until=?,lease=? WHERE event_id=?''', (payload, now, now+120, lease, row['event_id']))
        try:
            provider_id = self.deliver_email(payload, 'georeport-decision/' + row['event_id'])
            with self.connect() as db:
                db.execute("UPDATE notifications SET status='aceptada',provider_id=?,error=NULL,lease_until=0 WHERE event_id=? AND lease=?",
                           (provider_id, row['event_id'], lease))
        except Exception as error:
            retryable = self.retryable_email_error(error)
            attempts = row['attempts']+1
            state = 'pendiente' if retryable and attempts < 10 else 'fallida'
            message = 'No se pudo confirmar la aceptación del proveedor' if retryable else 'Proveedor rechazó la solicitud; revisar configuración'
            with self.connect() as db:
                db.execute('''UPDATE notifications SET status=?,error=?,next_at=?,lease_until=0
                    WHERE event_id=? AND lease=?''', (state, message, now+min(3600, 30*2**min(attempts,7)), row['event_id'], lease))
        return True

    # Distingue los fallos de correo que admiten un reintento de los rechazos definitivos.
    @staticmethod
    def retryable_email_error(error):
        if isinstance(error, smtplib.SMTPRecipientsRefused):
            return any(400 <= code < 500 for code, _ in error.recipients.values())
        if isinstance(error, smtplib.SMTPResponseException):
            return 400 <= error.smtp_code < 500
        return not isinstance(error, urllib.error.HTTPError) or error.code in (409, 429) or error.code >= 500

    # Lee los datos que el servidor usa para autenticarse ante Gmail por SMTP.
    @staticmethod
    def smtp_settings():
        return (os.environ.get('GEOREPORT_SMTP_USER', '').strip(),
                os.environ.get('GEOREPORT_SMTP_APP_PASSWORD', '').replace(' ', '').strip())

    # Determina el remitente configurado para el proveedor de correo activo.
    def sender_email(self):
        username, password = self.smtp_settings()
        return username if username or password else os.environ.get('GEOREPORT_MAIL_FROM')

    # Comprueba si el servidor tiene los datos necesarios para enviar correos.
    def mail_configured(self):
        username, password = self.smtp_settings()
        if username or password:
            return bool(password) and valid_email(username)
        return bool(os.environ.get('RESEND_API_KEY')) and valid_email(self.sender_email())

    # Envía el mensaje por Gmail SMTP cuando está configurado o por la API de Resend.
    def deliver_email(self, payload, idempotency_key):
        username, password = self.smtp_settings()
        if username and password:
            return self.send_smtp_email(payload, idempotency_key, username, password)
        return self.send_email(payload, idempotency_key)

    # Construye el mensaje de correo y lo envía por una conexión SMTP cifrada.
    @staticmethod
    def send_smtp_email(payload, idempotency_key, username, password):
        data = json.loads(payload)
        message_id = f"<{hashlib.sha256(idempotency_key.encode()).hexdigest()}@{username.rsplit('@', 1)[1]}>"
        message = EmailMessage()
        message['From'] = username
        message['To'] = ', '.join(data['to'])
        message['Subject'] = data['subject']
        message['Message-ID'] = message_id
        message.set_content(data['text'])
        if data.get('html'):
            message.add_alternative(data['html'], subtype='html')
        connection = smtplib.SMTP_SSL('smtp.gmail.com', 465, timeout=20, context=ssl.create_default_context())
        try:
            connection.login(username, password)
            connection.send_message(message, from_addr=username, to_addrs=data['to'])
        finally:
            connection.close()
        return message_id

    # Envía el correo a Resend y devuelve el identificador confirmado por el proveedor.
    @staticmethod
    def send_email(payload, idempotency_key):
        request = urllib.request.Request('https://api.resend.com/emails', data=payload.encode(), headers={
            'Authorization': 'Bearer ' + os.environ['RESEND_API_KEY'],
            'Content-Type': 'application/json', 'Idempotency-Key': idempotency_key,
            'User-Agent': 'GeoREport/1.0'})
        # Se deshabilitan redirecciones para no reenviar credenciales fuera del proveedor.
        opener = urllib.request.build_opener(NoRedirect())
        with opener.open(request, timeout=30) as response:
            result = json.loads(response.read(65536))
        if not isinstance(result.get('id'), str) or not result['id']:
            raise ValueError('Respuesta incompleta')
        return result['id']

    def message(self, row):
        """Genera español breve, HTML escapado y alternativa de texto con datos del servidor."""
        approved = row['state'] == 'APROBADO'
        action = 'aprobada' if approved else 'rechazada'
        subject = 'GeoREport: tu incidencia fue ' + action
        lines = [f"Incidencia: {row['report_id']}", f"Tipo: {row['category']}",
                 f"Fecha del reporte: {datetime.fromtimestamp(row['created_at']/1000, timezone.utc).isoformat()}",
                 f"Fecha de decisión: {row['decided_at']}",
                 'Tu incidencia fue aprobada. Aprobada no significa resuelta.' if approved else 'Motivo del rechazo: ' + row['reason']]
        return json.dumps({'from': self.sender_email(), 'to': [row['email']], 'subject': subject,
                           'text': '\n'.join(lines), 'html': '<html lang="es"><body><h2>GeoREport</h2>' + ''.join('<p>'+html.escape(line)+'</p>' for line in lines) + '</body></html>'}, ensure_ascii=False)

    def run(self, stop):
        """Procesa ambas colas en segundo plano y mantiene los eventos ante fallos temporales."""
        while not stop.is_set():
            worked = False
            for process in (self.process_one, self.process_password_reset):
                if stop.is_set():
                    break
                try:
                    if process():
                        worked = True
                except Exception:
                    continue
            stop.wait(1 if worked else 5)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """Impide redirecciones del envío autenticado."""
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        """Delega el rechazo HTTP sin construir otra solicitud con credenciales."""
        return None


def main():
    """Provisiona cuentas mediante acceso al servidor; imprime la credencial una sola vez."""
    parser = argparse.ArgumentParser(description='Provisionar cuenta GeoREport en servidor')
    parser.add_argument('--database', default=database_url())
    parser.add_argument('--account', required=True)
    parser.add_argument('--email', default='')
    parser.add_argument('--role', choices=['CIUDADANO', 'ADMINISTRADOR'], default='CIUDADANO')
    args = parser.parse_args()
    print(Moderation(args.database).provision(args.account, args.email, args.role))


if __name__ == '__main__':
    main()
