"""PostgreSQL para el servidor; SQLite explícito para pruebas y lectura de legado."""
import os
import re
import sqlite3

DEFAULT_DATABASE = 'postgresql:///georeport'
WRITE_LOCK = 7340182501


def database_url():
    return os.environ.get('GEOREPORT_DATABASE_URL', DEFAULT_DATABASE)


def is_postgres(target):
    return str(target).startswith(('postgresql://', 'postgres://'))


class ClosingConnection(sqlite3.Connection):
    def __exit__(self, *args):
        try:
            return super().__exit__(*args)
        finally:
            self.close()


class PostgresConnection:
    """Conexión por transacción, filas por nombre/posición y cierre garantizado."""
    def __init__(self, target):
        import psycopg2
        from psycopg2.extras import DictCursor
        self.connection = psycopg2.connect(target, connect_timeout=10, cursor_factory=DictCursor)

    def execute(self, statement, parameters=()):
        # Solo se adapta SQL interno, nunca texto proporcionado por un cliente.
        if statement.strip().upper() == 'BEGIN IMMEDIATE':
            statement = 'SELECT pg_advisory_xact_lock(%s)'
            parameters = (WRITE_LOCK,)
        else:
            statement = statement.replace('?', '%s')
            if statement.startswith('INSERT OR IGNORE INTO '):
                statement = statement.replace('INSERT OR IGNORE INTO ', 'INSERT INTO ', 1) + ' ON CONFLICT DO NOTHING'
        cursor = self.connection.cursor()
        cursor.execute(statement, parameters)
        return cursor

    def executescript(self, script):
        # SQLite INTEGER/REAL no tienen el mismo rango/precisión en PostgreSQL.
        script = re.sub(r'\bINTEGER\b', 'BIGINT', script)
        script = re.sub(r'\bREAL\b', 'DOUBLE PRECISION', script)
        for statement in script.split(';'):
            if statement.strip():
                self.execute(statement)

    def __enter__(self):
        return self

    def __exit__(self, kind, value, traceback):
        try:
            if kind is None:
                self.connection.commit()
            else:
                self.connection.rollback()
        finally:
            self.connection.close()


def connect(target, *, named_rows=False):
    if is_postgres(target):
        return PostgresConnection(target)
    db = sqlite3.connect(str(target), timeout=20, factory=ClosingConnection)
    if named_rows:
        db.row_factory = sqlite3.Row
    db.execute('PRAGMA foreign_keys=ON')
    db.execute('PRAGMA synchronous=FULL')
    return db
