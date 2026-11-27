import base64
import os
from pathlib import Path
import tempfile
import unittest
from institution.database import connect
from institution.moderation import Moderation
from institution.server import Repository
from institution.test_database import isolated_database
from scripts.migrate_to_postgres import migrate


@unittest.skipUnless(os.environ.get('GEOREPORT_TEST_DATABASE_URL'), 'Requiere PostgreSQL de pruebas')
class MigrationTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.target = isolated_database(self, self.tmp.name)
        self.source = Path(self.tmp.name) / 'source.sqlite3'
        service = Moderation(self.source)
        Repository(self.source)
        self.token = service.provision('owner', 'owner@example.com', 'CIUDADANO')
        self.actor = service.authenticate(self.token)
        self.photo = b'\xff\xd8\xff\xd9'
        service.sync(self.actor, dict(id='report', category='Bache', created_at=1795467600000, ticket=12345,
                     description='Bache grande', location='Calle', latitude=-2.19, longitude=-79.88,
                     location_confirmed=True, photo=base64.b64encode(self.photo).decode()), ['Bache'])
        admin = service.authenticate(service.provision('admin', 'admin@example.com', 'ADMINISTRADOR'))
        self.event = service.decide(admin, 'report', dict(state='APROBADO', reason=''))['id']
        service.read_notification(self.actor, self.event)

    def test_import_preserves_all_values_and_can_repeat(self):
        before = self.source.read_bytes()
        backup, counts = migrate(self.source, self.target)
        self.assertTrue(backup.exists())
        self.assertEqual(before, self.source.read_bytes())
        self.assertEqual(2, counts['accounts'])
        self.assertEqual(1, counts['notification_reads'])
        self.assertEqual(1, counts['report_details'])
        service = Moderation(self.target)
        self.assertEqual(self.actor, service.authenticate(self.token))
        item = service.inbox(self.actor)['items'][0]
        self.assertTrue(item['is_read'])
        self.assertEqual(self.event, item['id'])
        self.assertEqual(1795467600000, self._created_at())
        self.assertEqual(self.photo, service.report_photo(self.actor, 'report'))
        migrate(self.source, self.target)
        self.assertEqual(1, len(service.inbox(self.actor)['items']))

    def _created_at(self):
        with connect(self.target) as db:
            return db.execute('SELECT created_at FROM moderation_reports').fetchone()[0]

    def test_conflict_rolls_back_every_insert(self):
        service = Moderation(self.target)
        service.provision('owner', 'different@example.com', 'CIUDADANO')
        with self.assertRaises(ValueError):
            migrate(self.source, self.target)
        with connect(self.target) as db:
            self.assertEqual(1, db.execute('SELECT COUNT(*) FROM accounts').fetchone()[0])
            self.assertEqual(0, db.execute('SELECT COUNT(*) FROM moderation_reports').fetchone()[0])

    def test_transaction_rolls_back_on_failure(self):
        Moderation(self.target)
        with self.assertRaises(RuntimeError):
            with connect(self.target) as db:
                db.execute('INSERT INTO accounts VALUES (?,?,?,?)', ('rollback', 'r@example.com', 'CIUDADANO', 'hash'))
                raise RuntimeError('abort')
        with connect(self.target) as db:
            self.assertEqual(0, db.execute('SELECT COUNT(*) FROM accounts').fetchone()[0])
