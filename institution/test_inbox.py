"""La bandeja solo expone validaciones propias y conserva las lecturas."""
import tempfile
import unittest
from pathlib import Path
from institution.moderation import Moderation, ModerationError
from institution.test_database import isolated_database


class InboxTest(unittest.TestCase):
    def test_approval_is_unique_private_and_read_persists(self):
        with tempfile.TemporaryDirectory() as directory:
            path = isolated_database(self, directory)
            service = Moderation(path)
            actors = {}
            for name, role in [('admin', 'ADMINISTRADOR'), ('owner', 'CIUDADANO'), ('other', 'CIUDADANO')]:
                actors[name] = service.authenticate(service.provision(name, name+'@example.com', role))
            service.sync(actors['owner'], dict(id='report', category='Bache', created_at=1), ['Bache'])
            self.assertEqual([], service.inbox(actors['owner'])['items'])
            decision = dict(state='APROBADO', reason='')
            service.decide(actors['admin'], 'report', decision)
            service.decide(actors['admin'], 'report', decision)
            items = service.inbox(actors['owner'])['items']
            self.assertEqual(1, len(items))
            self.assertIs(items[0]['is_read'], False)
            self.assertEqual([], service.inbox(actors['other'])['items'])
            with self.assertRaises(ModerationError):
                service.read_notification(actors['other'], items[0]['id'])
            service.read_notification(actors['owner'], items[0]['id'])
            service.read_notification(actors['owner'], items[0]['id'])
            self.assertIs(Moderation(path).inbox(actors['owner'])['items'][0]['is_read'], True)

    def test_rejection_does_not_announce_validation(self):
        with tempfile.TemporaryDirectory() as directory:
            service = Moderation(isolated_database(self, directory))
            admin = service.authenticate(service.provision('a', 'a@example.com', 'ADMINISTRADOR'))
            owner = service.authenticate(service.provision('u', 'u@example.com', 'CIUDADANO'))
            service.sync(owner, dict(id='r', category='Bache', created_at=1), ['Bache'])
            service.decide(admin, 'r', dict(state='RECHAZADO', reason='Sin evidencia'))
            self.assertEqual([], service.inbox(owner)['items'])
