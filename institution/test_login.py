from institution.test_database import isolated_database
"""Pruebas HTTP del login único y de los permisos del administrador."""
import hashlib
import base64
import json
from pathlib import Path
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer

from institution.moderation import Moderation, ModerationError
from institution.server import Repository, handler, CATEGORIES


class LoginTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.path = isolated_database(self, self.tmp.name)
        self.moderation = Moderation(self.path)
        self.password = 'password-test'
        salt = '12'*16
        digest = hashlib.sha256((salt+self.password).encode()).digest()
        for _ in range(9999):
            digest = hashlib.sha256(digest).digest()
        for email, role in [('admin@example.com', 'ADMINISTRADOR'), ('citizen@example.com', 'CIUDADANO')]:
            self.moderation.import_password(email, role, salt, digest.hex())
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), handler(Repository(self.path), 'integration-test', {'obras-demo': 'portal-test'}))
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()
        self.url = f'http://127.0.0.1:{self.server.server_port}'

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()
        self.tmp.cleanup()

    def request(self, path, data=None, token='', *, binary=False):
        request = urllib.request.Request(self.url+path, data=None if data is None else json.dumps(data).encode(),
            headers={'Content-Type': 'application/json', 'Authorization': 'Bearer '+token,
                     'Idempotency-Key': 'login-test:obras-demo'})
        try:
            with urllib.request.urlopen(request, timeout=3) as response:
                return response.status, response.read() if binary else json.load(response)
        except urllib.error.HTTPError as error:
            return error.code, json.load(error)

    def login(self, email='admin@example.com'):
        status, value = self.request('/moderation/login', dict(email=email, password=self.password))
        self.assertEqual(200, status)
        return value['token']

    def test_login_rejects_wrong_password_unknown_user_and_role_override(self):
        for data in [dict(email='admin@example.com', password='wrong'), dict(email='unknown@example.com', password=self.password)]:
            self.assertEqual(401, self.request('/moderation/login', data)[0])
        self.assertEqual(400, self.request('/moderation/login', dict(email='citizen@example.com', password=self.password, role='ADMINISTRADOR'))[0])
        self.assertEqual(401, self.request('/institutions')[0])

    def test_admin_can_migrate_decide_retry_and_send_with_same_login(self):
        token = self.login()
        self.assertEqual('ADMINISTRADOR', self.request('/moderation/session', token=token)[1]['role'])
        metadata = dict(id='login-test', category=CATEGORIES[0], created_at=int(time.time()*1000), email='legacy@example.com')
        self.assertEqual(200, self.request('/moderation/import', metadata, token)[0])
        self.assertEqual(200, self.request('/moderation/import', metadata, token)[0])
        conflict = dict(metadata, email='different@example.com')
        self.assertEqual(409, self.request('/moderation/import', conflict, token)[0])
        status, decision = self.request('/moderation/reports/login-test/decision', dict(state='APROBADO', reason=''), token)
        self.assertEqual(200, status)
        self.assertEqual('APROBADO', decision['state'])
        self.assertEqual('pendiente', decision['notification'])
        repeated = self.request('/moderation/reports/login-test/decision', dict(state='APROBADO', reason=''), token)[1]
        self.assertEqual(decision['id'], repeated['id'])
        self.assertEqual(200, self.request('/moderation/reports/login-test/retry', {}, token)[0])
        self.assertEqual(['obras-demo'], [item['id'] for item in self.request('/institutions', token=token)[1]])
        report = dict(report_id='login-test', category=CATEGORIES[0], description='Prueba aislada',
            location=dict(latitude=-2.19, longitude=-79.88), created_at='2026-11-06T12:00:00Z',
            photo='data:image/jpeg;base64,/9j/2Q==', institution='obras-demo')
        first = self.request('/reports', report, token)
        self.assertEqual(201, first[0])
        self.assertEqual(first[1], self.request('/reports', report, token)[1])
        self.assertEqual(403, self.request('/reports', token=token)[0])
        # La sesión sobrevive al reinicio y el destinatario sigue siendo el autor original.
        reopened = Moderation(self.path)
        self.assertEqual('ADMINISTRADOR', reopened.authenticate(token)['role'])
        with reopened.connect() as db:
            author = db.execute('SELECT a.email FROM accounts a JOIN moderation_reports r ON r.author=a.id WHERE r.id=?', ('login-test',)).fetchone()
            self.assertEqual('legacy@example.com', author['email'])

    def test_citizen_cannot_import_decide_or_send(self):
        token = self.login('citizen@example.com')
        self.assertEqual(403, self.request('/moderation/import', {}, token)[0])
        self.assertEqual(403, self.request('/moderation/reports/test/decision', dict(state='APROBADO', reason=''), token)[0])
        self.assertEqual(401, self.request('/reports', {}, token)[0])
        self.assertEqual(401, self.request('/institutions', token=token)[0])

    def test_report_history_and_original_photo_are_persistent_and_private(self):
        token = self.login('citizen@example.com')
        admin = self.login()
        other = self.moderation.provision('another-citizen', 'other@example.com', 'CIUDADANO')
        path = '/moderation/reports'
        metadata = dict(id='citizen-report', category=CATEGORIES[0], created_at=1795467600000)
        self.assertEqual(200, self.request(path, metadata, token)[0])
        decision = self.request(path+'/citizen-report/decision', dict(state='APROBADO', reason=''), admin)[1]
        photo = bytes(range(256)) * 100
        report = dict(metadata, ticket=23456, description='Daño en la calzada', location='Calle principal',
                      latitude=-2.190123456, longitude=-79.880123456, location_confirmed=True)
        self.assertEqual(400, self.request(path, dict(report, photo='inválida'), token)[0])
        self.assertEqual([], self.request(path, token=token)[1]['reports'])
        self.assertEqual(200, self.request(path, report, token)[0])
        report['photo'] = base64.b64encode(photo).decode()
        for _ in range(2):
            self.assertEqual(200, self.request(path, report, token)[0])
        self.assertEqual(409, self.request(path, dict(report, description='Otro contenido'), token)[0])
        self.assertEqual(409, self.request(path, report, other)[0])
        self.assertEqual(400, self.request(path, dict(report, user_email='other@example.com'), token)[0])
        self.assertEqual(403, self.request(path, report, admin)[0])

        history = self.request(path, token=self.login('citizen@example.com'))[1]['reports']
        self.assertEqual(1, len(history))
        row = history[0]
        for key in ('id', 'ticket', 'category', 'description', 'location', 'latitude', 'longitude', 'created_at'):
            self.assertEqual(report[key], row[key])
        self.assertEqual(('citizen@example.com', 1, 1, decision['id'], 'APROBADO'),
                         tuple(row[key] for key in ('user_email', 'location_confirmed', 'has_photo', 'decision_id', 'state')))
        self.assertNotIn('photo', row)
        self.assertEqual(history, self.request(path, token=admin)[1]['reports'])
        self.assertEqual([], self.request(path, token=other)[1]['reports'])
        photo_path = path+'/citizen-report/photo'
        self.assertEqual((200, photo), self.request(photo_path, token=token, binary=True))
        self.assertEqual((200, photo), self.request(photo_path, token=admin, binary=True))
        self.assertEqual(404, self.request(photo_path, token=other)[0])
        reopened = Moderation(self.path)
        self.assertEqual(photo, reopened.report_photo(reopened.authenticate(token), 'citizen-report'))

    def test_logout_expiry_and_wrong_role_import(self):
        token = self.login()
        self.assertEqual(200, self.request('/moderation/logout', {}, token)[0])
        self.assertEqual(401, self.request('/moderation/session', token=token)[0])
        token = self.login()
        with self.moderation.connect() as db:
            db.execute('UPDATE sessions SET expires=0')
        self.assertEqual(401, self.request('/moderation/session', token=token)[0])
        with self.assertRaises(ValueError):
            self.moderation.import_password('citizen@example.com', 'ADMINISTRADOR', '00'*16, '00'*32)


if __name__ == '__main__':
    unittest.main()
