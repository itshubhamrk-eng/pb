// StaffBook server: login, roles, data storage and backups. Needs only Node.
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { distance } = require('./logic.js');

const SESSION_MS = 12 * 3600e3;
const LOCK_MS = 15 * 60e3;
const MAX_BODY = 5e6;
const PUBLIC = { '/': ['index.html', 'text/html'], '/logic.js': ['logic.js', 'text/javascript'] };

const emptyData = () => ({ staff: [], attendance: {}, paid: {}, rules: { lateFine: 50, radius: 100 }, shop: null });
const pad = (n) => String(n).padStart(2, '0');
const day = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;

const hash = (password, salt = crypto.randomBytes(16).toString('hex')) =>
  ({ salt, hash: crypto.scryptSync(password, salt, 64).toString('hex') });
const matches = (password, user) =>
  crypto.timingSafeEqual(Buffer.from(hash(password, user.salt).hash, 'hex'), Buffer.from(user.hash, 'hex'));

class HttpError extends Error {
  constructor(status, message) { super(message); this.status = status; }
}
const need = (ok, message, status = 400) => { if (!ok) throw new HttpError(status, message); };

// The app puts ids, codes and numbers into HTML, so reject anything unexpected.
function validate(data) {
  const id = /^[A-Za-z0-9_-]{1,40}$/;
  const num = (v) => Number.isFinite(v) && v >= 0;
  const obj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
  const time = (v) => v === undefined || /^\d\d:\d\d$/.test(v);
  const bad = 'Data is not in the expected shape';
  need(obj(data) && Array.isArray(data.staff) && obj(data.attendance) && obj(data.paid) && obj(data.rules), bad);
  need(num(data.rules.lateFine) && num(data.rules.radius), bad);
  need(data.shop === null || (obj(data.shop) && Number.isFinite(data.shop.lat) && Number.isFinite(data.shop.lng)), bad);
  for (const s of data.staff) {
    need(obj(s) && id.test(s.id) && typeof s.name === 'string' && typeof s.role === 'string', bad);
    need(['monthly', 'daily'].includes(s.type) && num(s.rate) && num(s.advance) && num(s.installment), bad);
  }
  for (const [date, marks] of Object.entries(data.attendance)) {
    need(/^\d{4}-\d\d-\d\d$/.test(date) && obj(marks), bad);
    for (const [staffId, m] of Object.entries(marks)) {
      need(id.test(staffId) && obj(m), bad);
      need(m.s === undefined || ['P', 'L', 'H', 'A', 'V'].includes(m.s), bad);
      need((m.ot === undefined || num(m.ot)) && time(m.in) && time(m.at), bad);
      need(m.pending === undefined || /^[\w ,:]{1,80}$/.test(m.pending), bad);
    }
  }
  for (const [month, slips] of Object.entries(data.paid)) {
    need(/^\d{4}-\d\d$/.test(month) && obj(slips), bad);
    for (const [staffId, p] of Object.entries(slips)) {
      need(id.test(staffId) && obj(p) && obj(p.days), bad);
      need(['base', 'overtime', 'fine', 'advance', 'net'].every((k) => num(p[k])), bad);
      need(Object.values(p.days).every(num), bad);
    }
  }
}

function createStore(dir) {
  const file = path.join(dir, 'db.json');
  const backups = path.join(dir, 'backups');
  fs.mkdirSync(backups, { recursive: true, mode: 0o700 });
  const state = fs.existsSync(file)
    ? JSON.parse(fs.readFileSync(file, 'utf8'))
    : { version: 1, users: [], data: emptyData() };

  const prune = (prefix, keep) => fs.readdirSync(backups).filter((f) => f.startsWith(prefix)).sort().slice(0, -keep)
    .forEach((f) => fs.unlinkSync(path.join(backups, f)));

  // Keeps the copy from before the first change of each hour and each day.
  function backup(now = new Date()) {
    if (!fs.existsSync(file)) return;
    for (const name of [`hour-${day(now)}-${pad(now.getHours())}.json`, `day-${day(now)}.json`]) {
      const target = path.join(backups, name);
      if (!fs.existsSync(target)) fs.copyFileSync(file, target);
    }
    prune('hour-', 48);
    prune('day-', 30);
  }

  function save() {
    backup();
    fs.writeFileSync(file + '.tmp', JSON.stringify(state), { mode: 0o600 });
    fs.renameSync(file + '.tmp', file);
  }

  const keepCopy = () => fs.existsSync(file) && fs.copyFileSync(file, path.join(backups, `before-restore-${Date.now()}.json`));

  return { state, save, keepCopy };
}

function createServer({ dir = path.join(__dirname, 'data'), secure = false } = {}) {
  const store = createStore(dir);
  const { state } = store;
  const sessions = new Map();
  const failures = new Map();

  const commit = () => { state.version++; store.save(); };
  const userView = (u) => ({ username: u.username, role: u.role, staffId: u.staffId });

  function credentials(body) {
    const username = String(body.username || '').trim().toLowerCase();
    const password = String(body.password || '');
    need(/^[a-z0-9._-]{3,30}$/.test(username), 'Username: 3 to 30 letters, numbers, dot, dash');
    need(password.length >= 8 && password.length <= 200, 'Password needs at least 8 characters');
    return { username, password };
  }

  function startSession(res, user) {
    const token = crypto.randomBytes(32).toString('hex');
    sessions.set(token, { username: user.username, expires: Date.now() + SESSION_MS });
    res.setHeader('Set-Cookie', `sid=${token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=${SESSION_MS / 1000}${secure ? '; Secure' : ''}`);
  }

  const tokenOf = (req) => /(?:^|;\s*)sid=([a-f0-9]+)/.exec(req.headers.cookie || '')?.[1];
  function currentUser(req) {
    const session = sessions.get(tokenOf(req));
    if (!session || session.expires < Date.now()) return null;
    return state.users.find((u) => u.username === session.username) || null;
  }
  const endSessions = (username) => sessions.forEach((s, t) => { if (s.username === username) sessions.delete(t); });

  // Staff see their own record, attendance and payslips only.
  function staffData(user) {
    const me = state.data.staff.find((s) => s.id === user.staffId);
    const today = state.data.attendance[day(new Date())]?.[user.staffId] || {};
    const slips = Object.entries(state.data.paid).filter(([, m]) => m[user.staffId]).map(([month, m]) => ({ month, net: m[user.staffId].net }));
    return { name: me?.name || '', today, slips: slips.sort((a, b) => b.month.localeCompare(a.month)) };
  }

  const routes = {
    'GET /api/session': ({ user }) => ({ setup: state.users.length === 0, user: user && userView(user) }),

    'POST /api/setup': ({ body, res, req }) => {
      need(state.users.length === 0, 'Owner account already exists', 403);
      need(['127.0.0.1', '::1', '::ffff:127.0.0.1'].includes(req.socket.remoteAddress) && !req.headers['x-forwarded-for'],
        'Create the owner account on the server computer itself', 403);
      const { username, password } = credentials(body);
      const user = { username, role: 'owner', ...hash(password) };
      state.users.push(user);
      commit();
      startSession(res, user);
      return { user: userView(user) };
    },

    'POST /api/login': ({ body, res }) => {
      const username = String(body.username || '').trim().toLowerCase();
      const fail = failures.get(username);
      need(!(fail && fail.count >= 5 && fail.until > Date.now()), 'Too many wrong tries. Wait 15 minutes.', 429);
      const user = state.users.find((u) => u.username === username);
      if (!user || !matches(String(body.password || '').slice(0, 200), user)) {
        const count = fail && fail.until > Date.now() ? fail.count + 1 : 1;
        failures.set(username, { count, until: Date.now() + LOCK_MS });
        throw new HttpError(401, 'Wrong username or password');
      }
      failures.delete(username);
      startSession(res, user);
      return { user: userView(user) };
    },

    'POST /api/logout': ({ req }) => { sessions.delete(tokenOf(req)); return {}; },

    'GET /api/data': { role: 'owner', run: () => ({ version: state.version, data: state.data, logins: state.users.filter((u) => u.role === 'staff').map(userView) }) },

    'PUT /api/data': {
      role: 'owner',
      run: ({ body }) => {
        need(body.version === state.version, 'Data changed elsewhere. Reloaded.', 409);
        validate(body.data);
        state.data = body.data;
        const ids = new Set(state.data.staff.map((s) => s.id));
        state.users.filter((u) => u.role === 'staff' && !ids.has(u.staffId)).forEach((u) => endSessions(u.username));
        state.users = state.users.filter((u) => u.role === 'owner' || ids.has(u.staffId));
        commit();
        return { version: state.version };
      },
    },

    // Creates a staff login, or replaces the one that staff member already has.
    'POST /api/staff-login': {
      role: 'owner',
      run: ({ body }) => {
        need(state.data.staff.some((s) => s.id === body.staffId), 'Unknown staff member');
        const { username, password } = credentials(body);
        need(!state.users.some((u) => u.username === username && u.staffId !== body.staffId), 'Username is taken');
        state.users.filter((u) => u.staffId === body.staffId).forEach((u) => endSessions(u.username));
        state.users = state.users.filter((u) => u.staffId !== body.staffId);
        state.users.push({ username, role: 'staff', staffId: body.staffId, ...hash(password) });
        commit();
        return {};
      },
    },

    'POST /api/restore': {
      role: 'owner',
      run: ({ body }) => {
        validate(body.data);
        store.keepCopy();
        state.data = body.data;
        commit();
        return {};
      },
    },

    'GET /api/me': { role: 'staff', run: ({ user }) => staffData(user) },

    // Time and distance are worked out here, not taken from the phone.
    'POST /api/checkin': {
      role: 'staff',
      run: ({ user, body }) => {
        const now = new Date();
        const marks = (state.data.attendance[day(now)] ||= {});
        const mark = (marks[user.staffId] ||= {});
        need(!mark.in && !mark.pending && !mark.s, 'Attendance for today is already recorded', 409);
        const at = `${pad(now.getHours())}:${pad(now.getMinutes())}`;
        const here = Number.isFinite(body.lat) && Number.isFinite(body.lng) ? body : null;
        const away = here && state.data.shop ? distance(here, state.data.shop) : null;
        mark.at = at;
        if (away !== null && away <= state.data.rules.radius) { mark.s = 'P'; mark.in = at; }
        else mark.pending = away === null ? `${at}, location not verified` : `${at}, ${away} m from shop`;
        commit();
        return staffData(user);
      },
    },
  };

  async function readBody(req) {
    need((req.headers['content-type'] || '').startsWith('application/json'), 'JSON only', 415);
    let size = 0;
    const chunks = [];
    for await (const chunk of req) {
      size += chunk.length;
      need(size <= MAX_BODY, 'Request too large', 413);
      chunks.push(chunk);
    }
    try { return JSON.parse(Buffer.concat(chunks).toString() || '{}') || {}; }
    catch { throw new HttpError(400, 'Invalid JSON'); }
  }

  return http.createServer(async (req, res) => {
    const send = (status, value) => {
      res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
      res.end(JSON.stringify(value));
    };
    try {
      res.setHeader('X-Content-Type-Options', 'nosniff');
      res.setHeader('X-Frame-Options', 'DENY');
      const url = req.url.split('?')[0];
      if (req.method === 'GET' && Object.hasOwn(PUBLIC, url)) {
        const [name, type] = PUBLIC[url];
        res.writeHead(200, { 'Content-Type': `${type}; charset=utf-8`, 'Cache-Control': 'no-cache' });
        return res.end(fs.readFileSync(path.join(__dirname, name)));
      }
      const key = `${req.method} ${url}`;
      need(Object.hasOwn(routes, key), 'Not found', 404);
      const route = routes[key];
      const user = currentUser(req);
      if (route.role) {
        need(user, 'Log in first', 401);
        need(user.role === route.role, 'Not allowed', 403);
      }
      const body = req.method === 'GET' ? {} : await readBody(req);
      send(200, (route.run || route)({ req, res, body, user }));
    } catch (error) {
      if (!error.status) console.error(error);
      send(error.status || 500, { error: error.status ? error.message : 'Server error' });
    }
  });
}

module.exports = { createServer };

if (require.main === module) {
  const port = Number(process.env.PORT) || 8765;
  const host = process.env.HOST || '127.0.0.1';
  createServer({ secure: process.env.SECURE === '1' }).listen(port, host, () => console.log(`StaffBook on http://${host}:${port}`));
}
