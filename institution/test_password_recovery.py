"""Recuperación HTTP y correos de decisión mediante el transporte SMTP."""
import hashlib
import re
import smtplib
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch

from institution import test_login
from institution.moderation import Moderation
from institution.server import CATEGORIES


FORGOT = '/moderation/password/forgot'
RESET = '/moderation/password/reset'
EMAIL = 'citizen@example.com'
SENDER = 'georeport@gmail.com'


class PasswordRecoveryTest(unittest.TestCase):
    setUp = test_login.LoginTest.setUp
    tearDown = test_login.LoginTest.tearDown
    request = test_login.LoginTest.request
    login = test_login.LoginTest.login

    def configure(self):
        environment = patch.dict('os.environ', GEOREPORT_RESET_SECRET='a'*64,
                                 GEOREPORT_SMTP_USER=SENDER, GEOREPORT_SMTP_APP_PASSWORD='abcd efgh ijkl mnop')
        environment.start()
        self.addCleanup(environment.stop)

    def mail_code(self, connection):
        args, kwargs = connection.send_message.call_args
        self.assertEqual({'from_addr': SENDER, 'to_addrs': [EMAIL]}, kwargs)
        message, = args
        self.assertEqual(SENDER, message['From'])
        self.assertEqual(EMAIL, message['To'])
        self.assertEqual('GeoREport: restablece tu contraseña', message['Subject'])
        return re.search(r': ([0-9]{8})\n', message.get_content())[1]

    def reset(self, code, password='new-password', email=EMAIL):
        return self.request(RESET, dict(email=email, code=code, password=password))

    def test_smtp_code_changes_password_once_and_revokes_old_sessions(self):
        self.configure()
        old_session = self.login(EMAIL)
        self.assertEqual(202, self.request(FORGOT, {'email': ' CITIZEN@example.com '})[0])
        with patch('institution.moderation.smtplib.SMTP_SSL') as smtp:
            self.assertTrue(Moderation(self.path).process_password_reset())
            self.assertFalse(self.moderation.process_password_reset())
            smtp.assert_called_once()
            self.assertEqual(('smtp.gmail.com', 465), smtp.call_args.args)
            self.assertTrue(smtp.call_args.kwargs['context'].check_hostname)
            connection = smtp.return_value
            connection.login.assert_called_once_with(SENDER, 'abcdefghijklmnop')
            connection.send_message.assert_called_once()
            connection.close.assert_called_once()
            code = self.mail_code(connection)
        with self.moderation.connect() as db:
            row = db.execute('SELECT id,token_hash,created_at,expires FROM password_resets').fetchone()
            self.assertEqual(600, row['expires'] - row['created_at'])
            self.assertEqual(Moderation.reset_key(b'a'*64, 'recovery-verifier', f"{row['id']}:{code}"), row['token_hash'])
        self.assertEqual(400, self.reset(code, email='admin@example.com')[0])
        self.assertEqual(400, self.reset(code, password='short')[0])
        with ThreadPoolExecutor(max_workers=2) as pool:
            self.assertEqual([200, 400], sorted(pool.map(lambda _: self.reset(code)[0], range(2))))
        self.assertEqual(401, self.request('/moderation/session', token=old_session)[0])
        self.assertEqual(401, self.request('/moderation/login', {'email': EMAIL, 'password': self.password})[0])
        self.assertEqual(200, self.request('/moderation/login', {'email': EMAIL, 'password': 'new-password'})[0])

    def test_unknown_duplicate_and_ip_limited_requests_return_same_message(self):
        self.configure()
        expected = self.request(FORGOT, {'email': EMAIL})
        self.assertEqual(self.request(FORGOT, {'email': EMAIL.upper()}), expected)
        for index in range(12):
            self.assertEqual(self.request(FORGOT, {'email': f'unknown-{index}@example.com'}), expected)
        with self.moderation.connect() as db:
            self.assertEqual(10, db.execute('SELECT COUNT(*) FROM password_resets').fetchone()[0])
        with patch('institution.moderation.smtplib.SMTP_SSL') as smtp:
            while self.moderation.process_password_reset():
                pass
            smtp.assert_called_once()
            self.mail_code(smtp.return_value)

    def test_five_failures_lock_a_code_and_the_next_code_can_expire(self):
        self.configure()
        with patch('institution.moderation.smtplib.SMTP_SSL') as smtp:
            self.request(FORGOT, {'email': EMAIL})
            self.assertTrue(self.moderation.process_password_reset())
            code = self.mail_code(smtp.return_value)
            wrong = ('1' if code.startswith('0') else '0') + code[1:]
            for _ in range(5):
                self.assertEqual(400, self.reset(wrong)[0])
            self.assertEqual(400, self.reset(code)[0])
            with self.moderation.connect() as db:
                self.assertEqual(5, db.execute('SELECT failed_attempts FROM password_reset_codes').fetchone()[0])
                db.execute('UPDATE password_resets SET created_at=?', (time.time()-61,))
            self.assertEqual(202, self.request(FORGOT, {'email': EMAIL})[0])
            self.assertTrue(self.moderation.process_password_reset())
            replacement = self.mail_code(smtp.return_value)
        with self.moderation.connect() as db:
            self.assertEqual(1, db.execute('SELECT COUNT(*) FROM password_resets WHERE token_hash IS NOT NULL').fetchone()[0])
            db.execute('UPDATE password_resets SET expires=?', (time.time()-1,))
        self.assertEqual(400, self.reset(replacement)[0])
        self.login(EMAIL)

    def test_smtp_temporary_failure_retries_with_same_code_and_message_id(self):
        self.configure()
        self.request(FORGOT, {'email': EMAIL})
        with patch('institution.moderation.smtplib.SMTP_SSL') as smtp:
            connection = smtp.return_value
            connection.send_message.side_effect = [smtplib.SMTPDataError(451, b'temporary'), {}]
            self.assertTrue(self.moderation.process_password_reset())
            self.assertFalse(self.moderation.process_password_reset())
            with self.moderation.connect() as db:
                db.execute('UPDATE password_resets SET next_at=0')
            self.assertTrue(self.moderation.process_password_reset())
            first, last = (call.args[0] for call in connection.send_message.call_args_list)
            self.assertEqual(first['Message-ID'], last['Message-ID'])
            self.assertEqual(first.get_content(), last.get_content())

    def test_unconfigured_service_returns_same_error_without_queuing(self):
        with patch.dict('os.environ', GEOREPORT_SMTP_USER=SENDER, GEOREPORT_SMTP_APP_PASSWORD='', GEOREPORT_RESET_SECRET='a'*64):
            known = self.request(FORGOT, {'email': EMAIL})
            self.assertEqual(503, known[0])
            self.assertEqual(known, self.request(FORGOT, {'email': 'unknown@example.com'}))
        with self.moderation.connect() as db:
            self.assertEqual(0, db.execute('SELECT COUNT(*) FROM password_resets').fetchone()[0])

    def test_approval_sends_automatically_to_report_author(self):
        self.configure()
        citizen = self.moderation.authenticate(self.login(EMAIL))
        admin = self.moderation.authenticate(self.login())
        report = dict(id='smtp-report', category=CATEGORIES[0], created_at=1795467600000)
        self.moderation.sync(citizen, report, CATEGORIES)
        self.moderation.decide(admin, report['id'], {'state': 'APROBADO', 'reason': ''})
        with patch('institution.moderation.smtplib.SMTP_SSL') as smtp:
            self.assertTrue(self.moderation.process_one())
            self.assertFalse(self.moderation.process_one())
            smtp.assert_called_once()
            call = smtp.return_value.send_message.call_args
            self.assertEqual([EMAIL], call.kwargs['to_addrs'])
            self.assertEqual('GeoREport: tu incidencia fue aprobada', call.args[0]['Subject'])
        self.assertEqual('aceptada', self.moderation.status(admin, report['id'])['notification'])

    def test_existing_email_link_can_be_redeemed(self):
        self.configure()
        citizen = self.moderation.authenticate(self.login(EMAIL))
        token = 'a'*64
        digest = hashlib.sha256(token.encode()).hexdigest()
        now = time.time()
        with self.moderation.connect() as db:
            db.execute('''INSERT INTO password_resets(id,account,token_hash,email_key,ip_key,created_at,expires)
                VALUES (?,?,?,?,?,?,?)''', ('old-link', citizen['id'], digest, 'legacy-email', 'legacy-ip', now, now+600))
        self.assertEqual(200, self.request(RESET, {'token': token, 'password': 'new-password'})[0])
        self.assertEqual(400, self.request(RESET, {'token': token, 'password': 'other-password'})[0])
