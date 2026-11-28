'use strict';

const form = document.querySelector('#reset-form');
const password = document.querySelector('#password');
const confirmation = document.querySelector('#confirmation');
const statusMessage = document.querySelector('#status');
const submit = form.querySelector('button');
let token = window.location.hash.slice(1);
const invalidLink = 'El enlace es inválido o ha vencido. Solicita un código desde GeoREport.';

if (!/^[0-9a-f]{64}$/.test(token)) {
    statusMessage.textContent = invalidLink;
} else {
    history.replaceState(null, '', window.location.pathname);
    form.hidden = false;
}

/** Valida la confirmación y envía la nueva contraseña con la credencial del enlace vigente. */
form.addEventListener('submit', async (event) => {
    event.preventDefault();
    if (submit.disabled || !token) return;
    statusMessage.textContent = '';
    if (password.value !== confirmation.value) {
        statusMessage.textContent = 'Las contraseñas deben coincidir.';
        confirmation.focus();
        return;
    }
    submit.disabled = true;
    try {
        const response = await fetch('/moderation/password/reset', {
            method: 'POST',
            headers: {'Content-Type': 'application/json'},
            body: JSON.stringify({token, password: password.value}),
            credentials: 'omit',
        });
        const result = await response.json();
        if (response.ok && result.ok === true) {
            token = '';
            form.reset();
            form.hidden = true;
            statusMessage.textContent = 'Contraseña actualizada. Vuelve a GeoREport e inicia sesión con la nueva contraseña.';
        } else if (response.status === 400 && result.error === invalidLink) {
            token = '';
            form.reset();
            form.hidden = true;
            statusMessage.textContent = invalidLink;
        } else {
            statusMessage.textContent = response.status === 400 && result.error
                ? result.error : 'No se pudo guardar la contraseña. Inténtalo de nuevo.';
        }
    } catch {
        statusMessage.textContent = 'No se pudo conectar con GeoREport. Inténtalo de nuevo.';
    } finally {
        submit.disabled = false;
    }
});
