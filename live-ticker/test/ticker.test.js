import { beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';

const html = readFileSync(new URL('../index.html', import.meta.url), 'utf8');
const inOneHour = new Date(Date.now() + 3600_000).toISOString();
const inTwoHours = new Date(Date.now() + 7200_000).toISOString();

let dom;
let files;
let imports = 0;

/** Startet die Seite mit den Dateien aus `files` und wartet, bis die Altersgruppe geladen ist. */
async function startApp() {
  dom = new JSDOM(html, { url: 'http://localhost/' });
  const { window } = dom;
  window.HTMLElement.prototype.scrollIntoView = () => {};
  Object.assign(globalThis, {
    window,
    document: window.document,
    localStorage: window.localStorage,
    requestAnimationFrame: (cb) => cb(),
    fetch: async (url) => {
      const data = files[url.split('?')[0]];
      return { ok: data !== undefined, json: async () => structuredClone(data) };
    },
  });
  localStorage.setItem('tw_activeTab', 'u13');
  // Die Module merken sich DOM-Elemente beim Import, daher pro Test frisch laden
  globalThis.setInterval = () => 0;
  await loadFresh();
  document.dispatchEvent(new window.Event('DOMContentLoaded'));
  await new Promise((r) => setTimeout(r, 20));
}

async function loadFresh() {
  imports++;
  const { registerHooks } = await import('node:module');
  const hooks = registerHooks({
    resolve(specifier, context, next) {
      const result = next(specifier, context);
      if (result.url.includes('/live-ticker/js/')) {
        result.url = `${result.url.split('?')[0]}?run=${imports}`;
      }
      return result;
    },
  });
  await import(`../js/app.js?run=${imports}`);
  hooks.deregister();
}

const text = () => document.getElementById('match-list').textContent.replace(/\s+/g, ' ');
const click = (el) => el.dispatchEvent(new dom.window.Event('click', { bubbles: true }));

beforeEach(() => {
  files = {
    'data/tournament.json': {
      tournamentName: 'Testturnier',
      ageGroups: [{ id: 'u13', label: 'U13', file: 'data/u13.json' }],
    },
    'data/u13.json': {
      lastUpdated: new Date().toISOString(),
      matches: [
        { id: 1, startTime: inOneHour, field: 1, teamA: 'Bruchsal', teamB: 'Karlsbad', status: 'completed', scoreA: 12, scoreB: 0 },
        { id: 2, startTime: inOneHour, field: 1, teamA: 'Flehingen', teamB: 'Stutensee', status: 'completed', scoreA: null, scoreB: null },
      ],
      pauseTimes: [
        { startTime: inOneHour, endTime: inTwoHours, field: 1, description: 'Mittagessen' },
        { startTime: '2020-01-01T10:00:00+01:00', endTime: '2020-01-01T11:00:00+01:00', field: 1, description: 'Alte Pause' },
      ],
      tables: [
        { league: 'Liga 1', rows: [{ rank: 1, team: 'Bruch<b>sal', games: 1, goalsFor: 12, goalsAgainst: 0, points: 3 }] },
      ],
    },
  };
});

test('zeigt eingetragene Ergebnisse, auch mit null Punkten', async () => {
  await startApp();
  const scores = [...document.querySelectorAll('.match-card__score')].map((e) => e.textContent);
  assert.deepEqual(scores, ['12 : 0']);
});

test('zeigt kommende Pausen und blendet vergangene aus', async () => {
  await startApp();
  assert.match(text(), /Mittagessen/);
  assert.doesNotMatch(text(), /Alte Pause/);
});

test('Pausen bleiben sichtbar, wenn nach einem Team gefiltert wird', async () => {
  await startApp();
  click(document.getElementById('filter-btn'));
  const checkbox = document.querySelector('#filter-list input');
  checkbox.checked = true;
  checkbox.dispatchEvent(new dom.window.Event('change'));
  click(document.getElementById('filter-apply'));
  assert.match(text(), /Bruchsal/);
  assert.doesNotMatch(text(), /Flehingen/);
  assert.match(text(), /Mittagessen/);
});

test('Tabelle lässt sich umschalten und maskiert Mannschaftsnamen', async () => {
  await startApp();
  click(document.querySelector('[data-view="tables"]'));
  assert.match(text(), /Liga 1/);
  assert.match(text(), /Bruch<b>sal/);
  assert.match(text(), /12:0/);
  assert.equal(document.getElementById('filter-btn').hidden, true);
  click(document.querySelector('[data-view="matches"]'));
  assert.match(text(), /Flehingen/);
});

test('ältere Exporte ohne Tabellen zeigen einen Hinweis', async () => {
  delete files['data/u13.json'].tables;
  await startApp();
  click(document.querySelector('[data-view="tables"]'));
  assert.match(text(), /Noch keine Tabelle/);
});
