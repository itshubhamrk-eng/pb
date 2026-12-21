const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createServer } = require('./server.js');

const PASSWORD = 'test-only-password';

async function start(dir) {
  const server = createServer({ dir });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  const client = () => {
    let cookie = '';
    return async (method, url, body) => {
      const res = await fetch(base + url, { method, headers: { cookie, ...(body && { 'Content-Type': 'application/json' }) }, body: body && JSON.stringify(body) });
      cookie = res.headers.get('set-cookie')?.split(';')[0] || cookie;
      return { status: res.status, body: await res.json().catch(() => null) };
    };
  };
  return { base, client, stop: () => { server.closeAllConnections(); server.close(); } };
}

const person = (id, name) => ({ id, name, role: 'Helper', type: 'daily', rate: 500, advance: 0, installment: 0 });

test('login, roles, check-in, backups and restart', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'staffbook-'));
  const app = await start(dir);
  const owner = app.client(), staff = app.client(), nobody = app.client();

  assert.strictEqual((await nobody('GET', '/api/data')).status, 401);
  assert.strictEqual((await owner('POST', '/api/setup', { username: 'owner', password: 'short' })).status, 400);
  assert.strictEqual((await owner('POST', '/api/setup', { username: 'owner', password: PASSWORD })).status, 200);
  assert.strictEqual((await nobody('POST', '/api/setup', { username: 'other', password: PASSWORD })).status, 403);

  const first = (await owner('GET', '/api/data')).body;
  const data = { ...first.data, staff: [person('s1', 'Amit'), person('s2', 'Sana')] };
  assert.strictEqual((await owner('PUT', '/api/data', { version: first.version, data })).status, 200);
  assert.strictEqual((await owner('PUT', '/api/data', { version: first.version, data })).status, 409);
  const { version } = (await owner('GET', '/api/data')).body;
  const bad = { ...data, staff: [person('"><script>', 'x')] };
  assert.strictEqual((await owner('PUT', '/api/data', { version, data: bad })).status, 400);

  assert.strictEqual((await owner('POST', '/api/staff-login', { staffId: 's1', username: 'amit', password: PASSWORD })).status, 200);
  assert.strictEqual((await owner('POST', '/api/staff-login', { staffId: 's2', username: 'amit', password: PASSWORD })).status, 400);
  assert.strictEqual((await staff('POST', '/api/login', { username: 'amit', password: PASSWORD })).status, 200);
  assert.strictEqual((await staff('GET', '/api/data')).status, 403);
  assert.strictEqual((await staff('POST', '/api/restore', { data })).status, 403);
  const me = (await staff('GET', '/api/me')).body;
  assert.strictEqual(me.name, 'Amit');
  assert.ok(!JSON.stringify(me).includes('Sana'));

  const checked = await staff('POST', '/api/checkin', {});
  assert.match(checked.body.today.pending, /location not verified/);
  assert.strictEqual((await staff('POST', '/api/checkin', {})).status, 409);

  for (let i = 0; i < 5; i++) assert.strictEqual((await nobody('POST', '/api/login', { username: 'owner', password: 'wrong-password' })).status, 401);
  assert.strictEqual((await nobody('POST', '/api/login', { username: 'owner', password: PASSWORD })).status, 429);

  for (const url of ['/data/db.json', '/server.js', '/../server.js']) assert.strictEqual((await fetch(app.base + url)).status, 404);
  const stored = fs.readFileSync(path.join(dir, 'db.json'), 'utf8');
  assert.ok(!stored.includes(PASSWORD));
  assert.ok(fs.readdirSync(path.join(dir, 'backups')).some((f) => f.startsWith('day-')));

  await t.test('restore keeps a copy of what it replaced', async () => {
    assert.strictEqual((await owner('POST', '/api/restore', { data: { ...data, staff: [person('s2', 'Sana')] } })).status, 200);
    assert.strictEqual((await owner('GET', '/api/data')).body.data.staff.length, 1);
    assert.ok(fs.readdirSync(path.join(dir, 'backups')).some((f) => f.startsWith('before-restore-')));
  });

  app.stop();
  const again = await start(dir);
  const back = again.client();
  assert.strictEqual((await back('POST', '/api/login', { username: 'owner', password: PASSWORD })).status, 200);
  assert.strictEqual((await back('GET', '/api/data')).body.data.staff[0].name, 'Sana');
  again.stop();
  fs.rmSync(dir, { recursive: true });
});
