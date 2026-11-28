'use strict';
let token = '', generation = 0, detailRequest = 0;
/** Busca un elemento del portal por su identificador. */
const $ = id => document.getElementById(id);
const expectedInstitution = $('access').dataset.institution;
/** Consulta la API con la clave de la entidad y devuelve la respuesta JSON. */
async function api(path) {
  const response = await fetch(path, {headers: {Authorization: `Bearer ${token}`}, cache: 'no-store'});
  const data = await response.json();
  if (!response.ok) throw Error(data.error || 'No se pudo conectar');
  return data;
}
/** Crea un elemento de texto y lo incorpora al contenedor indicado. */
function text(parent, tag, value) { const node = document.createElement(tag); node.textContent = value; parent.append(node); return node; }
/** Actualiza la bandeja de recepciones para la sesión que sigue activa. */
async function refresh() {
  const current = generation;
  $('status').textContent = 'Cargando reportes…';
  try {
    const rows = await api('/reports');
    if (current !== generation) return;
    $('reports').replaceChildren();
    for (const row of rows) {
      const button = text($('reports'), 'button', `${row.category} · ${new Date(row.received_at).toLocaleString('es')} · ${row.receipt_id}`);
      // Abre la recepción que corresponde al botón seleccionado.
      button.onclick = () => detail(row.receipt_id);
    }
    $('status').textContent = rows.length ? `${rows.length} reportes recibidos` : 'Todavía no hay reportes recibidos.';
  } catch (e) { if(current === generation) $('status').textContent = `${e.message}. Pulse Actualizar para reintentar.`; }
}
/** Muestra la foto, la ubicación y el comprobante si el reporte seleccionado sigue vigente en la vista. */
async function detail(id) {
  const current = generation;
  const request = ++detailRequest;
  $('status').textContent = 'Cargando detalle…';
  try {
    const row = await api(`/reports/${encodeURIComponent(id)}`);
    if (current !== generation || request !== detailRequest) return;
    const panel = $('detail'); panel.replaceChildren();
    text(panel, 'h2', row.category);
    const image = document.createElement('img'); image.src = row.photo; image.alt = 'Evidencia del incidente recibido'; panel.append(image);
    text(panel, 'p', row.description);
    text(panel, 'p', `Ubicación del incidente: ${row.location.latitude}, ${row.location.longitude}`);
    text(panel, 'p', `Fecha del reporte: ${new Date(row.created_at).toLocaleString('es')}`);
    text(panel, 'p', `Comprobante: ${row.receipt_id} · Recibido: ${new Date(row.received_at).toLocaleString('es')}`);
    panel.hidden = false;
    $('status').textContent = 'Detalle actualizado';
  } catch(e) { if(current === generation && request === detailRequest) $('status').textContent = `${e.message}. Seleccione nuevamente el reporte para reintentar.`; }
}
/** Valida la clave, comprueba que corresponda al portal y abre la bandeja autorizada. */
$('access').onsubmit = async event => {
  event.preventDefault();
  const submit = $('access').querySelector('button');
  if (submit.disabled) return;
  submit.disabled = true;
  token = $('token').value;
  $('token').value = '';
  try {
    const institutions = await api('/institutions');
    if (institutions.length !== 1) throw Error('Use la clave de una institución, no la de integración');
    const [institution] = institutions;
    if (expectedInstitution && institution.id !== expectedInstitution) {
      throw Error('Introduce la clave de Gestión de Riesgos.');
    }
    const selector = $('institution');
    if (selector) {
      selector.replaceChildren();
      const option = text(selector, 'option', institution.name);
      option.value = institution.id;
    }
    $('access').hidden = true; $('workspace').hidden = false; await refresh();
  } catch(e) { token = ''; $('status').textContent = e.message; }
  finally { submit.disabled = false; }
};
$('refresh').onclick = refresh;
$('institution')?.addEventListener('change', refresh);
/** Cierra el acceso, limpia la evidencia visible e invalida las consultas pendientes. */
$('logout').onclick = () => { generation++; token = ''; $('reports').replaceChildren(); $('detail').replaceChildren(); $('detail').hidden = true; $('workspace').hidden = true; $('access').hidden = false; $('status').textContent = 'Sesión cerrada'; $('token').focus(); };
