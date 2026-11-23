"""Registro durable y acceso desde una instalación sin datos locales."""
import unittest
from concurrent.futures import ThreadPoolExecutor
from institution import test_login
from institution.moderation import Moderation


class RegistrationTest(unittest.TestCase):
    setUp = test_login.LoginTest.setUp
    tearDown = test_login.LoginTest.tearDown
    request = test_login.LoginTest.request
    login = test_login.LoginTest.login

    def new_account(self, **changes):
        data = dict(name='Persona de prueba', email='new@example.com', phone='0991234567', password='test-password')
        data.update(changes)
        return data

    def test_register_then_login_from_fresh_client_and_reopen(self):
        data = self.new_account()
        code, profile = self.request('/moderation/register', data)
        self.assertEqual(201, code)
        self.assertEqual('CIUDADANO', profile['role'])
        # No se comparte ninguna preferencia/token local con el siguiente cliente.
        reopened = Moderation(self.path)
        session = reopened.login(dict(email='NEW@EXAMPLE.COM', password=data['password']))
        self.assertEqual(data['name'], session['name'])
        self.assertEqual(data['phone'], session['phone'])
        actor = reopened.authenticate(session['token'])
        self.assertEqual('CIUDADANO', actor['role'])
        with reopened.connect() as db:
            saved = db.execute('SELECT digest FROM passwords WHERE account=?', (actor['id'],)).fetchone()[0]
            self.assertTrue(saved.startswith('pbkdf2_sha256$'))
            self.assertNotIn(data['password'], saved)
        self.assertNotIn('digest', session)
        self.assertNotIn('salt', session)
        self.assertEqual(200, self.request('/moderation/profile', token=session['token'])[0])
        self.assertEqual(401, self.request('/moderation/login', dict(email=data['email'], password='wrong'))[0])

    def test_duplicate_and_role_override_cannot_take_over_account(self):
        data = self.new_account()
        self.assertEqual(201, self.request('/moderation/register', data)[0])
        self.assertEqual(409, self.request('/moderation/register', self.new_account(email=' NEW@example.com ', password='different'))[0])
        self.assertEqual(400, self.request('/moderation/register', self.new_account(role='ADMINISTRADOR'))[0])
        self.assertEqual(409, self.request('/moderation/register', self.new_account(email='admin@example.com'))[0])
        session = self.request('/moderation/login', dict(email=data['email'], password=data['password']))[1]
        self.assertEqual('CIUDADANO', session['role'])

    def test_profile_persists_email_and_role_are_immutable(self):
        data = self.new_account()
        self.request('/moderation/register', data)
        token = self.request('/moderation/login', dict(email=data['email'], password=data['password']))[1]['token']
        change = dict(name='Nombre actualizado', phone='0987654321')
        self.assertEqual(401, self.request('/moderation/profile', change)[0])
        self.assertEqual(200, self.request('/moderation/profile', change, token)[0])
        self.assertEqual(400, self.request('/moderation/profile', dict(change, email='other@example.com'), token)[0])
        self.assertEqual(400, self.request('/moderation/profile', dict(change, role='ADMINISTRADOR'), token)[0])
        session = Moderation(self.path).login(dict(email=data['email'], password=data['password']))
        self.assertEqual(change['name'], session['name'])
        self.assertEqual(change['phone'], session['phone'])
        self.assertEqual(data['email'], session['email'])
        self.assertEqual('CIUDADANO', session['role'])
        other = self.login('citizen@example.com')
        self.assertNotEqual(change['name'], self.request('/moderation/profile', token=other)[1]['name'])

    def test_concurrent_registration_creates_one_account(self):
        with ThreadPoolExecutor(max_workers=3) as pool:
            results = list(pool.map(lambda _: self.request('/moderation/register', self.new_account()), range(3)))
        self.assertEqual([201, 409, 409], sorted(code for code, _ in results))

    def test_invalid_fields_leave_no_account(self):
        for values in [dict(name=''), dict(phone='123'), dict(password='123'), dict(email='invalid'), dict(phone=None)]:
            self.assertEqual(400, self.request('/moderation/register', self.new_account(**values))[0])
        with self.moderation.connect() as db:
            self.assertEqual(0, db.execute('SELECT COUNT(*) FROM accounts WHERE email=?', ('new@example.com',)).fetchone()[0])
