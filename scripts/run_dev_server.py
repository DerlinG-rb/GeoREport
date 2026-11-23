#!/usr/bin/env python3
"""Inicia el servidor USB local; genera claves de integración solo para este proceso."""
import json
import os
from pathlib import Path
import secrets
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from institution.server import main

os.environ.setdefault('GEOREPORT_INTEGRATION_TOKEN', secrets.token_urlsafe(32))
os.environ.setdefault('GEOREPORT_PORTAL_TOKENS', json.dumps({
    name: secrets.token_urlsafe(32) for name in ('obras-demo', 'ambiente-demo')
}))
main()
