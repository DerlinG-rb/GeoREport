#!/usr/bin/env python3
"""Vincula una cuenta debug existente al servidor, sin pedir ni exportar su contraseña."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from institution.moderation import Moderation
from institution.database import database_url

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--email', required=True)
parser.add_argument('--serial', required=True)
parser.add_argument('--adb', default='adb')
parser.add_argument('--database', default=database_url())
args = parser.parse_args()
email = args.email.strip().lower()
raw = subprocess.check_output([args.adb, '-s', args.serial, 'exec-out', 'run-as',
                               'com.example.georeport', 'cat', 'shared_prefs/georeport_users.xml'])
users = json.loads(ET.fromstring(raw).find("./string[@name='users']").text)
user = users.get(email)
if not user:
    parser.error('La cuenta no existe en esta instalación')
if not user.get('salt') or not user.get('hash'):
    parser.error('Esta cuenta es una copia del perfil remoto; inicia sesión directamente contra el servidor')
Moderation(args.database).import_password(email, user.get('role', 'CIUDADANO'), user['salt'], user['hash'], user.get('name') if user.get('phone') else None, user.get('phone') or None)
print('Cuenta vinculada al servidor. Inicie sesión con el mismo correo y contraseña de la app.')
