// Gemeinsame Helfer für Seiten der Admin-Oberfläche

/** Ruft das Backend auf und wirft bei Fehlern dessen Meldung. */
async function request(path, options = {}) {
  let response;
  try {
    response = await fetch(BASE_API_URL + path, {
      ...options,
      headers: options.body === undefined ? {} : { 'Content-Type': 'application/json' }
    });
  } catch {
    throw new Error('Das Backend ist nicht erreichbar.');
  }
  const text = await response.text();
  if (!response.ok) {
    throw new Error(response.status < 500 && text ? text : `Fehler ${response.status} im Backend.`);
  }
  return text ? JSON.parse(text) : null;
}

/** Zeigt eine Erfolgs- oder Fehlermeldung als reinen Text an. */
function showNotice(element, success, message) {
  element.textContent = message;
  element.className = message === '' ? 'hidden' : `px-4 py-3 rounded border ${success
    ? 'bg-green-100 border-green-200 text-green-800'
    : 'bg-red-100 border-red-200 text-red-800'}`;
}
