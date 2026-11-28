#!/usr/bin/env python3
"""Inicia el servidor USB local; genera claves de integración solo para este proceso."""
import ipaddress
import json
import os
from pathlib import Path
import secrets
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from institution.server import RISK_INSTITUTION_ID, main


# Prepara las credenciales temporales y arranca el servidor local de GeoREport.
def run():
    os.environ.setdefault('GEOREPORT_INTEGRATION_TOKEN', secrets.token_urlsafe(32))
    generated_risk_key = None
    if 'GEOREPORT_PORTAL_TOKENS' not in os.environ:
        risk_key = os.environ.get('GEOREPORT_RISK_PORTAL_KEY')
        if not risk_key:
            generated_risk_key = risk_key = secrets.token_urlsafe(32)
        portals = {name: secrets.token_urlsafe(32) for name in ('obras-demo', 'ambiente-demo')}
        portals[RISK_INSTITUTION_ID] = risk_key
        os.environ['GEOREPORT_PORTAL_TOKENS'] = json.dumps(portals)

    # Muestra en una terminal interactiva la dirección y la clave temporal cuando el servidor escucha en el equipo local.
    def show_local_portal(address):
        host, port = address
        if generated_risk_key and sys.stdout.isatty() and ipaddress.ip_address(host).is_loopback:
            print(f'Portal de Gestión de Riesgos: http://localhost:{port}/gestion-de-riesgos/', flush=True)
            print(f'Clave temporal del portal: {generated_risk_key}', flush=True)

    main(on_listening=show_local_portal)


if __name__ == '__main__':
    run()
