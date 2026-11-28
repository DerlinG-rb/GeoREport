#!/usr/bin/env python3
"""Copia SQLite a PostgreSQL en una transacción y conserva el origen y un respaldo."""
import argparse
from datetime import datetime, timezone
from pathlib import Path
import sqlite3
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from institution.database import connect, database_url, is_postgres
from institution.moderation import Moderation
from institution.server import Repository

# Orden de dependencia de claves foráneas.
TABLES = ('accounts', 'moderation_reports', 'report_details', 'decisions', 'notifications',
          'passwords', 'account_profiles', 'sessions', 'notification_reads', 'received')


# Crea un respaldo de SQLite, importa sus registros a PostgreSQL y verifica su contenido antes de confirmar.
def migrate(source_path, target, backup_path=None):
    if not is_postgres(target):
        raise ValueError('El destino debe ser PostgreSQL')
    source_path = Path(source_path).resolve(strict=True)
    if backup_path is None:
        stamp = datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
        backup_path = source_path.with_name(source_path.name + '.' + stamp + '.backup')
    backup_path = Path(backup_path)
    # Crear de forma exclusiva; no sobrescribir nunca una copia anterior.
    with backup_path.open('xb'):
        pass
    backup_path.chmod(0o600)
    source = sqlite3.connect(source_path.as_uri() + '?mode=ro', uri=True)
    try:
        with sqlite3.connect(backup_path) as backup:
            source.backup(backup)
    finally:
        source.close()
    Repository(target)
    Moderation(target)
    counts = {}
    with sqlite3.connect(backup_path) as snapshot, connect(target) as destination:
        destination.execute('BEGIN IMMEDIATE')
        tables = {row[0] for row in snapshot.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        for table in TABLES:
            if table not in tables:
                counts[table] = 0
                continue
            columns = [row[1] for row in snapshot.execute(f'PRAGMA table_info("{table}")')]
            names = ','.join('"' + name + '"' for name in columns)
            rows = snapshot.execute(f'SELECT {names} FROM "{table}"')
            slots = ','.join('?' for _ in columns)
            # Las tablas tienen una PK simple; se comprueba también el contenido.
            primary = next(row[1] for row in snapshot.execute(f'PRAGMA table_info("{table}")') if row[5])
            primary_index = columns.index(primary)
            counts[table] = 0
            for row in rows:
                destination.execute(f'INSERT INTO "{table}" ({names}) VALUES ({slots}) ON CONFLICT DO NOTHING', row)
                actual = destination.execute(f'SELECT {names} FROM "{table}" WHERE "{primary}"=?', (row[primary_index],)).fetchone()
                if actual is None or tuple(bytes(value) if isinstance(value, memoryview) else value for value in actual) != row:
                    raise ValueError(f'Conflicto en {table}; se revierte toda la importación')
                counts[table] += 1
    return backup_path, counts


# Lee los argumentos de la migración y muestra el respaldo generado y los totales verificados.
def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', default='institution/received.sqlite3')
    parser.add_argument('--database', default=database_url())
    args = parser.parse_args()
    backup, counts = migrate(args.source, args.database)
    print('Respaldo SQLite:', backup)
    for table, count in counts.items():
        print(f'{table}: {count} registros verificados')
    print('Migración confirmada. El archivo SQLite original se conserva.')


if __name__ == '__main__':
    main()
