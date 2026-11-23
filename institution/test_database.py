"""Destinos aislados por prueba; PostgreSQL se activa con GEOREPORT_TEST_DATABASE_URL."""
import os
from pathlib import Path
from uuid import uuid4
from urllib.parse import parse_qsl, urlencode, urlsplit


def isolated_database(test, directory):
    target = os.environ.get('GEOREPORT_TEST_DATABASE_URL')
    if not target:
        return Path(directory) / 'test.sqlite3'
    import psycopg2
    from psycopg2 import sql
    schema = 'test_' + uuid4().hex
    with psycopg2.connect(target) as db:
        with db.cursor() as cursor:
            cursor.execute(sql.SQL('CREATE SCHEMA {}').format(sql.Identifier(schema)))

    def cleanup():
        with psycopg2.connect(target) as db:
            with db.cursor() as cursor:
                cursor.execute(sql.SQL('DROP SCHEMA {} CASCADE').format(sql.Identifier(schema)))
    test.addCleanup(cleanup)
    url = urlsplit(target)
    query = dict(parse_qsl(url.query))
    query['options'] = '-csearch_path=' + schema
    return target.split('?', 1)[0] + '?' + urlencode(query)
