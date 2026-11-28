"""PostgreSQL para el servidor; SQLite explícito para pruebas y lectura de legado."""
import os
import re
import sqlite3

DEFAULT_DATABASE = 'postgresql:///georeport'
WRITE_LOCK = 7340182501


# Obtiene la URL configurada para el almacenamiento del servidor.
def database_url():
    return os.environ.get('GEOREPORT_DATABASE_URL', DEFAULT_DATABASE)


# Identifica las URL que deben abrirse con el adaptador de PostgreSQL.
def is_postgres(target):
    return str(target).startswith(('postgresql://', 'postgres://'))


class ClosingConnection(sqlite3.Connection):
    # Finaliza la transacción de SQLite y cierra su conexión incluso si hay un error.
    def __exit__(self, *args):
        try:
            return super().__exit__(*args)
        finally:
            self.close()


class PostgresConnection:
    """Conexión por transacción, filas por nombre/posición y cierre garantizado."""
    # Abre una conexión PostgreSQL que devuelve filas accesibles por nombre o posición.
    def __init__(self, target):
        import psycopg2
        from psycopg2.extras import DictCursor
        self.connection = psycopg2.connect(target, connect_timeout=10, cursor_factory=DictCursor)

    # Adapta el SQL interno y ejecuta una instrucción con sus parámetros.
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

    # Ajusta los tipos del esquema y ejecuta las instrucciones en PostgreSQL.
    def executescript(self, script):
        # SQLite INTEGER/REAL no tienen el mismo rango/precisión en PostgreSQL.
        script = re.sub(r'\bINTEGER\b', 'BIGINT', script)
        script = re.sub(r'\bREAL\b', 'DOUBLE PRECISION', script)
        for statement in script.split(';'):
            if statement.strip():
                self.execute(statement)

    # Entrega el adaptador para usarlo como contexto de una transacción.
    def __enter__(self):
        return self

    # Confirma la transacción si termina correctamente o la revierte si falla, y cierra la conexión.
    def __exit__(self, kind, value, traceback):
        try:
            if kind is None:
                self.connection.commit()
            else:
                self.connection.rollback()
        finally:
            self.connection.close()


# Selecciona el adaptador según el destino y configura SQLite cuando se usa una ruta local.
def connect(target, *, named_rows=False):
    if is_postgres(target):
        return PostgresConnection(target)
    db = sqlite3.connect(str(target), timeout=20, factory=ClosingConnection)
    if named_rows:
        db.row_factory = sqlite3.Row
    db.execute('PRAGMA foreign_keys=ON')
    db.execute('PRAGMA synchronous=FULL')
    return db
