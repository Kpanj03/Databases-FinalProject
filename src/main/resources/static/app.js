/* PASHA Boston Venue Manager - front end.
 * Plain JavaScript: every screen talks to the Spring Boot REST API with fetch(). */

// =====================================================================
//  API + small helpers
// =====================================================================
async function api(method, path, body) {
  const opts = { method, headers: {} };
  if (body !== undefined) {
    opts.headers['Content-Type'] = 'application/json';
    opts.body = JSON.stringify(body);
  }
  const res = await fetch(path, opts);
  if (res.status === 204) return null;
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = text; }
  if (!res.ok) throw new Error((data && data.message) || `Request failed (${res.status})`);
  return data;
}
const GET = (p) => api('GET', p);

const $ = (sel, root = document) => root.querySelector(sel);
const esc = (v) => String(v ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const money = (n) => (n === null || n === undefined || n === '') ? '—'
  : '$' + Number(n).toLocaleString('en-US', Number.isInteger(Number(n)) ? {} : { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const nice = (s) => String(s ?? '').replace(/_/g, ' ').toLowerCase().replace(/\b\w/g, (c) => c.toUpperCase());
const today = () => new Date().toLocaleDateString('en-CA');
const qs = (obj) => {
  const p = new URLSearchParams();
  Object.entries(obj).forEach(([k, v]) => { if (v !== '' && v !== null && v !== undefined && v !== false) p.set(k, v); });
  const s = p.toString();
  return s ? '?' + s : '';
};

function toast(msg, isError = false) {
  const t = $('#toast');
  t.textContent = msg;
  t.className = 'toast' + (isError ? ' error' : '');
  clearTimeout(toast._t);
  toast._t = setTimeout(() => t.classList.add('hidden'), isError ? 6000 : 3000);
}

const STATUS_COLORS = {
  PENDING: 'b-amber', CONFIRMED: 'b-blue', SEATED: 'b-violet', COMPLETED: 'b-green', CANCELLED: 'b-red', NO_SHOW: 'b-red',
  NEW: 'b-amber', CONTACTED: 'b-blue', QUOTED: 'b-violet', BOOKED: 'b-green', DECLINED: 'b-red',
  STANDARD: '', SILVER: 'b-blue', GOLD: 'b-gold', PLATINUM: 'b-violet',
};
const badge = (s) => `<span class="badge ${STATUS_COLORS[s] || ''}">${esc(nice(s))}</span>`;

// Cached lookup lists used to fill <select> menus
const cache = {};
async function lookup(name, path) {
  if (!cache[name]) cache[name] = await GET(path);
  return cache[name];
}
const clearCache = (...names) => names.forEach((n) => delete cache[n]);
const venues = () => lookup('venues', '/api/venues');
const employees = () => lookup('employees', '/api/employees');
const guestsList = () => lookup('guests', '/api/guests');
const productsList = () => lookup('products', '/api/products');
const suppliersList = () => lookup('suppliers', '/api/suppliers');

const venueOptions = async (filter) => (await venues()).filter(filter || (() => true)).map((v) => [v.venue_id, v.name]);
const guestOptions = async () => (await guestsList()).map((g) => [g.guest_id, `${g.first_name} ${g.last_name} · ${g.phone}`]);

// =====================================================================
//  Modal + forms
// =====================================================================
function openModal(title, html, wide = false) {
  $('#modal-title').textContent = title;
  $('#modal-body').innerHTML = html;
  $('.modal-card').classList.toggle('wide', wide);
  $('#modal').classList.remove('hidden');
}
function closeModal() { $('#modal').classList.add('hidden'); }
$('#modal-close').onclick = closeModal;
$('#modal').addEventListener('click', (e) => { if (e.target.id === 'modal') closeModal(); });
document.addEventListener('keydown', (e) => { if (e.key === 'Escape') closeModal(); });

/**
 * fields: [{ name, label, type, options:[[value,label]], required, full, step, placeholder }]
 * onSubmit(values) -> Promise. Errors from the API are shown inside the form.
 */
function formModal({ title, fields, values = {}, submitLabel = 'Save', onSubmit, onChange }) {
  const input = (f) => {
    const v = values[f.name] ?? f.default ?? '';
    const req = f.required ? 'required' : '';
    if (f.type === 'select') {
      const opts = (f.blank !== false ? `<option value="">${esc(f.blankLabel || '—')}</option>` : '') +
        f.options.map(([val, lab]) => `<option value="${esc(val)}" ${String(val) === String(v) ? 'selected' : ''}>${esc(lab)}</option>`).join('');
      return `<select name="${f.name}" ${req}>${opts}</select>`;
    }
    if (f.type === 'textarea') return `<textarea name="${f.name}" rows="3" ${req}>${esc(v)}</textarea>`;
    return `<input name="${f.name}" type="${f.type || 'text'}" value="${esc(v)}" ${req}
              ${f.step ? `step="${f.step}"` : ''} ${f.min !== undefined ? `min="${f.min}"` : ''} placeholder="${esc(f.placeholder || '')}">`;
  };
  openModal(title, `
    <form id="mform">
      <div class="form-grid">
        ${fields.map((f) => `<div class="field ${f.full ? 'full' : ''}" data-field="${f.name}">
            <label>${esc(f.label)}${f.required ? ' *' : ''}</label>${input(f)}</div>`).join('')}
      </div>
      <div class="form-error" id="mform-error"></div>
      <div class="form-foot">
        <button type="button" onclick="closeModal()">Cancel</button>
        <button type="submit" class="primary">${esc(submitLabel)}</button>
      </div>
    </form>`);
  const form = $('#mform');
  const read = () => {
    const out = {};
    fields.forEach((f) => {
      const raw = form.elements[f.name].value.trim();
      if (raw === '') out[f.name] = null;
      else if (f.type === 'number' || f.numeric) out[f.name] = Number(raw);
      else out[f.name] = raw;
    });
    return out;
  };
  if (onChange) form.addEventListener('change', (e) => onChange(e.target.name, read(), form));
  form.onsubmit = async (e) => {
    e.preventDefault();
    const btn = form.querySelector('button[type=submit]');
    btn.disabled = true;
    try {
      await onSubmit(read());
      closeModal();
    } catch (err) {
      $('#mform-error').textContent = err.message;
    } finally {
      btn.disabled = false;
    }
  };
  return form;
}

async function confirmDelete(what, path, after) {
  if (!confirm(`Delete ${what}? This can't be undone.`)) return;
  try {
    await api('DELETE', path);
    toast(`${what} deleted`);
    after && after();
  } catch (err) { toast(err.message, true); }
}

// =====================================================================
//  Table renderer
// =====================================================================
/** cols: [{ key, label, num, fmt(row) }]; actions(row) returns HTML for the last cell */
function table(cols, rows, actions, emptyMsg = 'Nothing to show') {
  if (!rows.length) return `<div class="table-wrap"><div class="empty">${esc(emptyMsg)}</div></div>`;
  return `<div class="table-wrap"><table>
    <thead><tr>${cols.map((c) => `<th class="${c.num ? 'num' : ''}">${esc(c.label)}</th>`).join('')}${actions ? '<th></th>' : ''}</tr></thead>
    <tbody>${rows.map((r, i) => `<tr data-i="${i}">${cols.map((c) =>
      `<td class="${c.num ? 'num' : ''}">${c.fmt ? c.fmt(r) : esc(r[c.key])}</td>`).join('')}
      ${actions ? `<td class="row-actions">${actions(r, i)}</td>` : ''}</tr>`).join('')}</tbody>
  </table></div>`;
}

// =====================================================================
//  Router
// =====================================================================
const views = {};
let current = 'dashboard';

function setActions(html) { $('#view-actions').innerHTML = html || ''; }

async function show(name) {
  current = name;
  closeModal();   // don't leave a pop-up from the previous screen on top of the new one
  document.querySelectorAll('#nav a').forEach((a) => a.classList.toggle('active', a.dataset.view === name));
  $('#view-title').textContent = document.querySelector(`#nav a[data-view="${name}"]`).textContent;
  setActions('');
  $('#view').innerHTML = '<div class="muted">Loading…</div>';
  try {
    await views[name]();
  } catch (err) {
    $('#view').innerHTML = `<div class="card"><h3>Couldn't load this page</h3><p class="muted">${esc(err.message)}</p>
      <p class="muted">Is the Spring Boot app running and connected to MariaDB?</p></div>`;
  }
}
const refresh = () => show(current);
document.querySelectorAll('#nav a').forEach((a) => (a.onclick = () => { location.hash = a.dataset.view; }));
window.addEventListener('hashchange', () => show(location.hash.slice(1) || 'dashboard'));

// =====================================================================
//  Dashboard
// =====================================================================
views.dashboard = async () => {
  const [s, upcoming, inquiries, low] = await Promise.all([
    GET('/api/reports/summary'),
    GET('/api/reservations' + qs({ from: today() })),
    GET('/api/inquiries?status=NEW'),
    GET('/api/inventory/low-stock'),
  ]);
  setActions(`<button class="primary" onclick="newReservation()">+ New reservation</button>`);
  const next = upcoming.filter((r) => r.status === 'PENDING' || r.status === 'CONFIRMED')
    .sort((a, b) => (a.reservation_date + a.arrival_time).localeCompare(b.reservation_date + b.arrival_time)).slice(0, 8);
  $('#view').innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="label">Upcoming reservations</div><div class="value">${s.upcoming_reservations}</div></div>
      <div class="kpi"><div class="label">Awaiting confirmation</div><div class="value">${s.pending_reservations}</div></div>
      <div class="kpi"><div class="label">New event inquiries</div><div class="value">${s.new_inquiries}</div></div>
      <div class="kpi"><div class="label">Items below par</div><div class="value">${s.low_stock_items}</div></div>
      <div class="kpi gold"><div class="label">Bottle revenue this month</div><div class="value">${money(s.bottle_revenue_this_month)}</div></div>
      <div class="kpi gold"><div class="label">Booked private events</div><div class="value">${money(s.booked_event_value)}</div></div>
    </div>
    <div class="grid-2">
      <div class="card">
        <div class="card-head"><div><h3>Next VIP reservations</h3><div class="sub">Pending and confirmed, soonest first</div></div>
          <a onclick="location.hash='reservations'">All reservations →</a></div>
        ${table([
          { label: 'Date', fmt: (r) => `${esc(r.reservation_date)} <span class="muted">${esc(r.arrival_time)}</span>` },
          { label: 'Guest', fmt: (r) => esc(r.guest_name) },
          { label: 'Venue / table', fmt: (r) => `${esc(r.venue_name.replace(' Nightclub', ''))} · ${esc(r.table_number)}` },
          { label: 'Status', fmt: (r) => badge(r.status) },
        ], next, null, 'No upcoming reservations')}
      </div>
      <div class="card">
        <div class="card-head"><div><h3>New private event inquiries</h3><div class="sub">Nobody has contacted these guests yet</div></div>
          <a onclick="location.hash='events'">Pipeline →</a></div>
        ${table([
          { label: 'Guest', fmt: (r) => esc(r.guest_name) },
          { label: 'Event', fmt: (r) => `${esc(nice(r.event_type))} · ${r.headcount} ppl` },
          { label: 'Venue', key: 'venue_name' },
          { label: 'Waiting', num: true, fmt: (r) => r.hours_open > 48 ? `<span class="badge b-red">${Math.round(r.hours_open / 24)}d</span>` : `${r.hours_open}h` },
        ], inquiries, null, 'Inbox zero')}
      </div>
    </div>
    <div class="card">
      <div class="card-head"><div><h3>Reorder list</h3><div class="sub">Everything below par level across all venues</div></div>
        <a onclick="location.hash='inventory'">Inventory →</a></div>
      ${table([
        { label: 'Venue', key: 'venue' }, { label: 'Product', key: 'product' },
        { label: 'On hand', key: 'qty_on_hand', num: true }, { label: 'Par', key: 'par_level', num: true },
        { label: 'Reorder', key: 'reorder_qty', num: true }, { label: 'Cost', num: true, fmt: (r) => money(r.reorder_cost) },
        { label: 'Supplier', fmt: (r) => `${esc(r.supplier)} <span class="muted">${esc(r.supplier_phone)}</span>` },
      ], low.slice(0, 10), null, 'Everything is stocked to par')}
    </div>`;
};

// =====================================================================
//  VIP Reservations
// =====================================================================
const resFilters = { venueId: '', day: '', month: '', year: '', status: '', from: '' };
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const opt = (val, label, cur) => `<option value="${val}" ${String(val) === String(cur) ? 'selected' : ''}>${label}</option>`;

views.reservations = async () => {
  setActions(`<button class="primary" onclick="newReservation()">+ New reservation</button>`);
  const clubs = await venueOptions((v) => v.venue_type === 'NIGHTCLUB');
  const rows = await GET('/api/reservations' + qs(resFilters));
  const statuses = ['PENDING', 'CONFIRMED', 'SEATED', 'COMPLETED', 'CANCELLED', 'NO_SHOW'];
  $('#view').innerHTML = `
    <div class="filters">
      <select id="f-venue"><option value="">All nightclubs</option>${clubs.map(([v, l]) => `<option value="${v}" ${String(v) === resFilters.venueId ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select>
      <select id="f-day" title="Day" style="min-width:90px"><option value="">Any day</option>${Array.from({ length: 31 }, (_, i) => opt(i + 1, String(i + 1).padStart(2, '0'), resFilters.day)).join('')}</select>
      <select id="f-month" title="Month" style="min-width:110px"><option value="">Any month</option>${MONTHS.map((m, i) => opt(i + 1, `${String(i + 1).padStart(2, '0')} · ${m}`, resFilters.month)).join('')}</select>
      <select id="f-year" title="Year" style="min-width:100px"><option value="">Any year</option>${[0, 1, 2, 3].map((k) => new Date().getFullYear() - 1 + k).map((y) => opt(y, y, resFilters.year)).join('')}</select>
      <select id="f-status"><option value="">Any status</option>${statuses.map((s) => `<option ${s === resFilters.status ? 'selected' : ''} value="${s}">${nice(s)}</option>`).join('')}</select>
      <label class="check"><input id="f-upcoming" type="checkbox" ${resFilters.from ? 'checked' : ''}> Upcoming only</label>
      <button onclick="Object.assign(resFilters,{venueId:'',day:'',month:'',year:'',status:'',from:''});refresh()">Clear</button>
      <span class="muted">${rows.length} reservation${rows.length === 1 ? '' : 's'}</span>
    </div>
    ${table([
      { label: '#', key: 'reservation_id' },
      { label: 'Night', fmt: (r) => `${esc(r.reservation_date)} <span class="muted">${esc(r.arrival_time)}</span>` },
      { label: 'Guest', fmt: (r) => `${esc(r.guest_name)} ${r.vip_tier !== 'STANDARD' ? badge(r.vip_tier) : ''}` },
      { label: 'Venue', fmt: (r) => esc(r.venue_name) },
      { label: 'Table', fmt: (r) => `${esc(r.table_number)} <span class="muted">${esc(r.section)}</span>` },
      { label: 'Party', num: true, fmt: (r) => `${r.party_size}/${r.seats}` },
      { label: 'Promoter', fmt: (r) => r.promoter_name ? esc(r.promoter_name) : '<span class="muted">—</span>' },
      { label: 'Bottles', num: true, fmt: (r) => `${money(r.bottle_total)} <span class="muted">/ ${money(r.minimum_spend)}</span>` },
      { label: 'Status', fmt: (r) => `<select class="status-select" data-id="${r.reservation_id}" style="width:auto">${statuses.map((s) =>
          `<option value="${s}" ${s === r.status ? 'selected' : ''}>${nice(s)}</option>`).join('')}</select>` },
    ], rows, (r) => `<button class="small" onclick="reservationDetail(${r.reservation_id})">Bottles</button>
                     <button class="small" onclick="editReservation(${r.reservation_id})">Edit</button>
                     <button class="small danger" onclick="confirmDelete('Reservation #${r.reservation_id}','/api/reservations/${r.reservation_id}',refresh)">Delete</button>`,
       'No reservations match these filters')}`;

  $('#f-venue').onchange = (e) => { resFilters.venueId = e.target.value; refresh(); };
  ['day', 'month', 'year'].forEach((k) => ($(`#f-${k}`).onchange = (e) => { resFilters[k] = e.target.value; refresh(); }));
  $('#f-status').onchange = (e) => { resFilters.status = e.target.value; refresh(); };
  $('#f-upcoming').onchange = (e) => { resFilters.from = e.target.checked ? today() : ''; refresh(); };
  document.querySelectorAll('.status-select').forEach((sel) => (sel.onchange = async () => {
    try {
      await api('PATCH', `/api/reservations/${sel.dataset.id}/status`, { status: sel.value });
      toast(`Reservation #${sel.dataset.id} → ${nice(sel.value)}`);
    } catch (err) { toast(err.message, true); refresh(); }
  }));
};

/** Booking form: pick a club, night and party size first, then only open tables are offered. */
async function reservationForm(existing) {
  const clubs = await venueOptions((v) => v.venue_type === 'NIGHTCLUB');
  const guests = await guestOptions();
  const staff = await employees();
  const promotersFor = (venueId) => staff.filter((e) => e.role === 'PROMOTER' && String(e.venue_id) === String(venueId))
    .map((e) => [e.employee_id, `${e.first_name} ${e.last_name}`]);

  const v0 = existing ? {
    venueId: existing.venue_id, reservationDate: existing.reservation_date, partySize: existing.party_size,
    guestId: existing.guest_id, tableId: existing.table_id, promoterId: existing.promoter_id ?? '',
    arrivalTime: existing.arrival_time, deposit: existing.deposit, status: existing.status, notes: existing.notes ?? '',
  } : { reservationDate: today(), arrivalTime: '23:00', partySize: 6, deposit: 0, status: 'PENDING' };

  const fields = [
    { name: 'venueId', label: 'Nightclub', type: 'select', options: clubs, required: true, numeric: true },
    { name: 'reservationDate', label: 'Night', type: 'date', required: true },
    { name: 'partySize', label: 'Party size', type: 'number', min: 1, required: true },
    { name: 'arrivalTime', label: 'Arrival time', type: 'time', required: true },
    { name: 'tableId', label: 'Available table', type: 'select', options: [], required: true, numeric: true, blankLabel: 'Pick club, night and party size' },
    { name: 'promoterId', label: 'Promoter (optional)', type: 'select', options: [], numeric: true, blankLabel: 'No promoter' },
    { name: 'guestId', label: 'Guest', type: 'select', options: guests, required: true, numeric: true, full: true },
    { name: 'deposit', label: 'Deposit ($)', type: 'number', min: 0, step: '0.01' },
    { name: 'status', label: 'Status', type: 'select', blank: false, options: ['PENDING', 'CONFIRMED', 'SEATED', 'COMPLETED', 'CANCELLED', 'NO_SHOW'].map((s) => [s, nice(s)]) },
    { name: 'notes', label: 'Notes', type: 'textarea', full: true },
  ];

  const loadTables = async (vals, form) => {
    const tableSel = form.elements.tableId;
    const promoSel = form.elements.promoterId;
    promoSel.innerHTML = '<option value="">No promoter</option>' + promotersFor(vals.venueId)
      .map(([id, n]) => `<option value="${id}" ${String(id) === String(v0.promoterId) ? 'selected' : ''}>${esc(n)}</option>`).join('');
    if (!vals.venueId || !vals.reservationDate) { tableSel.innerHTML = '<option value="">Pick club, night and party size</option>'; return; }
    let open = await GET(`/api/venues/${vals.venueId}/available-tables` + qs({ date: vals.reservationDate, partySize: vals.partySize || 1 }));
    // when editing, the table this reservation already holds counts as available
    if (existing && String(existing.venue_id) === String(vals.venueId) && existing.reservation_date === vals.reservationDate
        && !open.some((t) => t.table_id === existing.table_id)) {
      open = [{ table_id: existing.table_id, table_number: existing.table_number, section: existing.section, seats: existing.seats, minimum_spend: existing.minimum_spend }, ...open];
    }
    tableSel.innerHTML = open.length
      ? open.map((t) => `<option value="${t.table_id}" ${t.table_id === v0.tableId ? 'selected' : ''}>${esc(t.table_number)} · ${esc(t.section)} · ${t.seats} seats · ${money(t.minimum_spend)} min</option>`).join('')
      : '<option value="">No tables free for that night and party size</option>';
  };

  const form = formModal({
    title: existing ? `Edit reservation #${existing.reservation_id}` : 'New VIP reservation',
    fields, values: v0, submitLabel: existing ? 'Save changes' : 'Book table',
    onChange: (name, vals, f) => { if (['venueId', 'reservationDate', 'partySize'].includes(name)) loadTables(vals, f); },
    onSubmit: async (vals) => {
      const { venueId, ...body } = vals;
      if (existing) await api('PUT', `/api/reservations/${existing.reservation_id}`, body);
      else await api('POST', '/api/reservations', body);
      toast(existing ? 'Reservation updated' : 'Table booked');
      refresh();
    },
  });
  loadTables(v0, form);
}
const newReservation = () => reservationForm(null);
const editReservation = async (id) => reservationForm(await GET(`/api/reservations/${id}`));

/** Reservation detail with bottle service: adding a bottle takes it out of that venue's inventory. */
async function reservationDetail(id) {
  const r = await GET(`/api/reservations/${id}`);
  const stock = await GET(`/api/inventory?venueId=${r.venue_id}`);
  const total = r.bottles.reduce((s, b) => s + Number(b.line_total), 0);
  openModal(`Reservation #${r.reservation_id} · ${r.guest_name}`, `
    <div class="detail">
      <div><span>Night</span>${esc(r.reservation_date)} at ${esc(r.arrival_time)}</div>
      <div><span>Venue / table</span>${esc(r.venue_name)} · ${esc(r.table_number)}</div>
      <div><span>Status</span>${badge(r.status)}</div>
      <div><span>Party</span>${r.party_size} of ${r.seats} seats</div>
      <div><span>Promoter</span>${esc(r.promoter_name || '—')}</div>
      <div><span>Deposit</span>${money(r.deposit)}</div>
    </div>
    ${r.notes ? `<p class="muted">“${esc(r.notes)}”</p>` : ''}
    <div class="card-head"><h3>Bottle service</h3>
      <span>${money(total)} of ${money(r.minimum_spend)} minimum ${total >= r.minimum_spend ? badge('COMPLETED').replace('Completed', 'Met') : ''}</span></div>
    ${table([
      { label: 'Bottle', key: 'product' }, { label: 'Qty', key: 'quantity', num: true },
      { label: 'Each', num: true, fmt: (b) => money(b.price_each) }, { label: 'Total', num: true, fmt: (b) => money(b.line_total) },
    ], r.bottles, (b) => `<button class="small danger" onclick="removeBottle(${id},${b.product_id})">Remove</button>`, 'No bottles ordered yet')}
    <div class="inline-form">
      <select id="bottle-product">${stock.filter((s) => s.qty_on_hand > 0).map((s) =>
        `<option value="${s.product_id}">${esc(s.product)} (${s.qty_on_hand} in stock)</option>`).join('')}</select>
      <input id="bottle-qty" type="number" min="1" value="1">
      <button class="primary" onclick="addBottle(${id})">Add bottles</button>
    </div>
    <div class="form-error" id="bottle-error"></div>`, true);
}
async function addBottle(id) {
  try {
    await api('POST', `/api/reservations/${id}/bottles`, { productId: Number($('#bottle-product').value), quantity: Number($('#bottle-qty').value) });
    await reservationDetail(id);
    toast('Bottles added; inventory updated');
    if (current === 'reservations') views.reservations();
  } catch (err) { $('#bottle-error').textContent = err.message; }
}
async function removeBottle(id, productId) {
  try {
    await api('DELETE', `/api/reservations/${id}/bottles/${productId}`);
    await reservationDetail(id);
    toast('Removed; bottles returned to inventory');
    if (current === 'reservations') views.reservations();
  } catch (err) { $('#bottle-error').textContent = err.message; }
}

// =====================================================================
//  Private events (pipeline board)
// =====================================================================
const EVENT_TYPES = ['BIRTHDAY', 'CORPORATE', 'BACHELOR', 'BACHELORETTE', 'WEDDING', 'PRODUCT_LAUNCH', 'OTHER'];
const INQ_STATUSES = ['NEW', 'CONTACTED', 'QUOTED', 'BOOKED', 'DECLINED'];
let inqVenue = '';

views.events = async () => {
  setActions(`<button class="primary" onclick="inquiryForm()">+ New inquiry</button>`);
  const all = await venueOptions();
  const rows = await GET('/api/inquiries' + qs({ venueId: inqVenue }));
  $('#view').innerHTML = `
    <div class="filters">
      <select id="inq-venue"><option value="">All venues</option>${all.map(([v, l]) => `<option value="${v}" ${String(v) === inqVenue ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select>
      <span class="muted">Click an inquiry to assign a manager, send a quote or book it.</span>
    </div>
    <div class="board">
      ${INQ_STATUSES.map((s) => {
        const col = rows.filter((r) => r.status === s);
        return `<div class="column"><h3>${nice(s)} <span>${col.length}</span></h3>
          ${col.map((r) => `<div class="inq" onclick="inquiryDetail(${r.inquiry_id})">
              <div class="t">${esc(r.guest_name)}</div>
              <div class="m">${esc(nice(r.event_type))} · ${r.headcount} guests<br>${esc(r.venue_name)} · ${esc(r.requested_date)}<br>
              Budget ${money(r.budget)}${r.quoted_price ? ` · Quote ${money(r.quoted_price)}` : ''}<br>
              ${r.manager_name ? esc(r.manager_name) : s === 'NEW' && r.hours_open > 48 ? `<span class="overdue">Waiting ${Math.round(r.hours_open / 24)} days</span>` : '<span class="muted">Unassigned</span>'}</div>
            </div>`).join('') || '<div class="muted">—</div>'}
        </div>`;
      }).join('')}
    </div>`;
  $('#inq-venue').onchange = (e) => { inqVenue = e.target.value; refresh(); };
};

async function inquiryForm(existing) {
  const fields = [
    { name: 'guestId', label: 'Guest', type: 'select', options: await guestOptions(), required: true, numeric: true, full: true },
    { name: 'venueId', label: 'Venue', type: 'select', options: await venueOptions(), required: true, numeric: true },
    { name: 'eventType', label: 'Event type', type: 'select', options: EVENT_TYPES.map((t) => [t, nice(t)]), required: true },
    { name: 'requestedDate', label: 'Requested date', type: 'date', required: true },
    { name: 'headcount', label: 'Headcount', type: 'number', min: 1, required: true },
    { name: 'budget', label: 'Budget ($)', type: 'number', min: 0, step: '0.01', required: true },
    { name: 'message', label: 'Message from guest', type: 'textarea', full: true },
  ];
  const vals = existing ? {
    guestId: existing.guest_id, venueId: existing.venue_id, eventType: existing.event_type, requestedDate: existing.requested_date,
    headcount: existing.headcount, budget: existing.budget, message: existing.message,
  } : {};
  formModal({
    title: existing ? `Edit inquiry #${existing.inquiry_id}` : 'New private event inquiry', fields, values: vals,
    submitLabel: existing ? 'Save' : 'Create inquiry',
    onSubmit: async (v) => {
      if (existing) {
        await api('PUT', `/api/inquiries/${existing.inquiry_id}`, {
          ...v, status: existing.status, assignedManagerId: existing.assigned_manager_id, quotedPrice: existing.quoted_price,
        });
      } else await api('POST', '/api/inquiries', v);
      toast(existing ? 'Inquiry updated' : 'Inquiry created');
      clearCache('guests');
      refresh();
    },
  });
}

async function inquiryDetail(id) {
  const r = await GET(`/api/inquiries/${id}`);
  window._inq = r;
  const managers = (await employees()).filter((e) => e.role === 'EVENT_MANAGER' || e.role === 'GENERAL_MANAGER')
    .map((e) => [e.employee_id, `${e.first_name} ${e.last_name} (${nice(e.role)}, ${e.venue_name})`]);
  openModal(`Inquiry #${r.inquiry_id} · ${nice(r.event_type)}`, `
    <div class="detail">
      <div><span>Guest</span>${esc(r.guest_name)}<br><span class="muted" style="text-transform:none">${esc(r.guest_email)} · ${esc(r.guest_phone)}</span></div>
      <div><span>Venue</span>${esc(r.venue_name)} <span class="muted">(cap. ${r.venue_capacity})</span></div>
      <div><span>Status</span>${badge(r.status)}</div>
      <div><span>Date</span>${esc(r.requested_date)}</div>
      <div><span>Headcount</span>${r.headcount}</div>
      <div><span>Budget</span>${money(r.budget)}</div>
    </div>
    ${r.message ? `<p class="muted">“${esc(r.message)}”</p>` : ''}
    <form id="progress">
      <div class="form-grid">
        <div class="field"><label>Assigned manager</label><select name="assignedManagerId"><option value="">Unassigned</option>
          ${managers.map(([v, l]) => `<option value="${v}" ${v === r.assigned_manager_id ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select></div>
        <div class="field"><label>Quoted price ($)</label><input name="quotedPrice" type="number" step="0.01" min="0" value="${r.quoted_price ?? ''}"></div>
        <div class="field full"><label>Move to</label><select name="status">${INQ_STATUSES.map((s) => `<option ${s === r.status ? 'selected' : ''} value="${s}">${nice(s)}</option>`).join('')}</select></div>
      </div>
      <div class="form-error" id="progress-error"></div>
      <div class="form-foot">
        <button type="button" class="danger" onclick="confirmDelete('Inquiry #${id}','/api/inquiries/${id}',()=>{closeModal();refresh()})">Delete</button>
        <button type="button" onclick="closeModal();inquiryForm(window._inq)">Edit details</button>
        <button type="submit" class="primary">Update</button>
      </div>
    </form>`);
  $('#progress').onsubmit = async (e) => {
    e.preventDefault();
    const f = e.target.elements;
    try {
      await api('PATCH', `/api/inquiries/${id}`, {
        status: f.status.value,
        assignedManagerId: f.assignedManagerId.value ? Number(f.assignedManagerId.value) : null,
        quotedPrice: f.quotedPrice.value ? Number(f.quotedPrice.value) : null,
      });
      closeModal(); toast('Inquiry updated'); refresh();
    } catch (err) { $('#progress-error').textContent = err.message; }
  };
}

// =====================================================================
//  Inventory
// =====================================================================
const invFilters = { venueId: '1', belowPar: false, category: '' };
const CATEGORIES = ['VODKA', 'TEQUILA', 'WHISKEY', 'COGNAC', 'RUM', 'GIN', 'CHAMPAGNE', 'WINE', 'BEER', 'MIXER'];

views.inventory = async () => {
  const all = await venueOptions();
  setActions(`<button onclick="addStockItem()">+ Stock a product</button>
              ${invFilters.venueId ? `<button class="primary" onclick="restockToPar()">Restock venue to par</button>` : ''}`);
  const rows = await GET('/api/inventory' + qs(invFilters));
  const value = rows.reduce((s, r) => s + Number(r.stock_value), 0);
  $('#view').innerHTML = `
    <div class="filters">
      <select id="i-venue"><option value="">All venues</option>${all.map(([v, l]) => `<option value="${v}" ${String(v) === invFilters.venueId ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select>
      <select id="i-cat"><option value="">All categories</option>${CATEGORIES.map((c) => `<option value="${c}" ${c === invFilters.category ? 'selected' : ''}>${nice(c)}</option>`).join('')}</select>
      <label class="check"><input id="i-low" type="checkbox" ${invFilters.belowPar ? 'checked' : ''}> Below par only</label>
      <span class="muted">${rows.length} items · stock value at cost ${money(value)}</span>
    </div>
    ${table([
      ...(invFilters.venueId ? [] : [{ label: 'Venue', key: 'venue_name' }]),
      { label: 'Product', fmt: (r) => `${esc(r.product)} <span class="muted">${esc(nice(r.category))}</span>` },
      { label: 'Stock vs par', fmt: (r) => {
          const pct = r.par_level ? Math.min(100, Math.round((r.qty_on_hand / r.par_level) * 100)) : 100;
          return `<div class="stock"><div class="stock-bar"><span class="${pct < 50 ? 'low' : pct < 100 ? 'mid' : ''}" style="width:${pct}%"></span></div>${r.qty_on_hand}/${r.par_level}</div>`;
        } },
      { label: 'Reorder', num: true, fmt: (r) => r.reorder_qty > 0 ? `<span class="badge b-red">${r.reorder_qty}</span>` : '<span class="muted">0</span>' },
      { label: 'Value', num: true, fmt: (r) => money(r.stock_value) },
      { label: 'Supplier', key: 'supplier_name' },
      { label: 'Counted', key: 'last_counted' },
    ], rows, (r) => `<button class="small" onclick="countStock(${r.venue_id},${r.product_id})">Count</button>
                     <button class="small" onclick="receiveStock(${r.venue_id},${r.product_id})">Receive</button>
                     <button class="small danger" onclick="confirmDelete('${esc(r.product).replace(/'/g, '')} at ${esc(r.venue_name)}','/api/inventory/${r.venue_id}/${r.product_id}',refresh)">Remove</button>`,
       'No inventory rows match')}`;
  $('#i-venue').onchange = (e) => { invFilters.venueId = e.target.value; refresh(); };
  $('#i-cat').onchange = (e) => { invFilters.category = e.target.value; refresh(); };
  $('#i-low').onchange = (e) => { invFilters.belowPar = e.target.checked; refresh(); };
};

async function countStock(v, p) {
  const r = await GET(`/api/inventory/${v}/${p}`);
  formModal({
    title: `Count · ${r.product} at ${r.venue_name}`,
    fields: [{ name: 'qtyOnHand', label: 'Bottles counted', type: 'number', min: 0, required: true },
             { name: 'parLevel', label: 'Par level', type: 'number', min: 0, required: true }],
    values: { qtyOnHand: r.qty_on_hand, parLevel: r.par_level }, submitLabel: 'Save count',
    onSubmit: async (vals) => { await api('PUT', `/api/inventory/${v}/${p}`, vals); toast('Count saved'); refresh(); },
  });
}
async function receiveStock(v, p) {
  const r = await GET(`/api/inventory/${v}/${p}`);
  formModal({
    title: `Delivery · ${r.product} at ${r.venue_name}`,
    fields: [{ name: 'quantity', label: 'Bottles received', type: 'number', min: 1, required: true }],
    values: { quantity: Math.max(r.reorder_qty, 1) }, submitLabel: 'Add to stock',
    onSubmit: async (vals) => { await api('POST', `/api/inventory/${v}/${p}/receive`, vals); toast('Delivery recorded'); refresh(); },
  });
}
async function addStockItem() {
  formModal({
    title: 'Stock a product at a venue',
    fields: [
      { name: 'venueId', label: 'Venue', type: 'select', options: await venueOptions(), required: true, numeric: true },
      { name: 'productId', label: 'Product', type: 'select', options: (await productsList()).map((p) => [p.product_id, p.name]), required: true, numeric: true },
      { name: 'qtyOnHand', label: 'On hand', type: 'number', min: 0, required: true },
      { name: 'parLevel', label: 'Par level', type: 'number', min: 0, required: true },
    ],
    values: { venueId: invFilters.venueId, qtyOnHand: 0, parLevel: 6 }, submitLabel: 'Add',
    onSubmit: async (vals) => { await api('POST', '/api/inventory', vals); toast('Product stocked'); refresh(); },
  });
}
async function restockToPar() {
  const name = (await venues()).find((v) => String(v.venue_id) === invFilters.venueId).name;
  if (!confirm(`Mark every below-par item at ${name} as restocked to par?`)) return;
  const r = await api('POST', `/api/inventory/${invFilters.venueId}/restock-to-par`);
  toast(`${r.itemsRestocked} items restocked at ${name}`);
  refresh();
}

// =====================================================================
//  Guests
// =====================================================================
const guestFilters = { search: '', tier: '' };

views.guests = async () => {
  setActions(`<button class="primary" onclick="guestForm()">+ New guest</button>`);
  const rows = await GET('/api/guests' + qs(guestFilters));
  $('#view').innerHTML = `
    <div class="filters">
      <input id="g-search" placeholder="Search name, email or phone" value="${esc(guestFilters.search)}" style="min-width:260px">
      <select id="g-tier"><option value="">Any tier</option>${['STANDARD', 'SILVER', 'GOLD', 'PLATINUM'].map((t) => `<option value="${t}" ${t === guestFilters.tier ? 'selected' : ''}>${nice(t)}</option>`).join('')}</select>
      <span class="muted">${rows.length} guests</span>
    </div>
    ${table([
      { label: 'Name', fmt: (g) => `<a onclick="guestHistory(${g.guest_id})">${esc(g.first_name)} ${esc(g.last_name)}</a>` },
      { label: 'Tier', fmt: (g) => badge(g.vip_tier) },
      { label: 'Email', key: 'email' }, { label: 'Phone', key: 'phone' },
      { label: 'Age', key: 'age', num: true },
      { label: 'Visits', key: 'reservations', num: true },
      { label: 'Lifetime spend', num: true, fmt: (g) => money(g.lifetime_spend) },
    ], rows, (g) => `<button class="small" onclick="guestForm(${g.guest_id})">Edit</button>
                     <button class="small danger" onclick="confirmDelete('${esc(g.first_name)} ${esc(g.last_name).replace(/'/g, '')}','/api/guests/${g.guest_id}',()=>{clearCache('guests');refresh()})">Delete</button>`,
       'No guests found')}`;
  const s = $('#g-search');
  s.oninput = () => { clearTimeout(s._t); s._t = setTimeout(() => { guestFilters.search = s.value; refresh().then(() => { const n = $('#g-search'); n.focus(); n.setSelectionRange(n.value.length, n.value.length); }); }, 300); };
  $('#g-tier').onchange = (e) => { guestFilters.tier = e.target.value; refresh(); };
};

async function guestForm(id) {
  const g = id ? await GET(`/api/guests/${id}`) : null;
  formModal({
    title: g ? `Edit ${g.first_name} ${g.last_name}` : 'New guest',
    fields: [
      { name: 'firstName', label: 'First name', required: true }, { name: 'lastName', label: 'Last name', required: true },
      { name: 'email', label: 'Email', type: 'email', required: true }, { name: 'phone', label: 'Phone', required: true },
      { name: 'dateOfBirth', label: 'Date of birth (21+)', type: 'date', required: true },
      { name: 'vipTier', label: 'VIP tier', type: 'select', blank: false, options: ['STANDARD', 'SILVER', 'GOLD', 'PLATINUM'].map((t) => [t, nice(t)]) },
    ],
    values: g ? { firstName: g.first_name, lastName: g.last_name, email: g.email, phone: g.phone, dateOfBirth: g.date_of_birth, vipTier: g.vip_tier } : {},
    onSubmit: async (v) => {
      if (g) await api('PUT', `/api/guests/${id}`, v); else await api('POST', '/api/guests', v);
      clearCache('guests'); toast(g ? 'Guest updated' : 'Guest added'); refresh();
    },
  });
}

async function guestHistory(id) {
  const h = await GET(`/api/guests/${id}/history`);
  const g = h.guest;
  openModal(`${g.first_name} ${g.last_name}`, `
    <div class="detail">
      <div><span>Tier</span>${badge(g.vip_tier)}</div>
      <div><span>Contact</span>${esc(g.email)}<br>${esc(g.phone)}</div>
      <div><span>Lifetime spend</span>${money(g.lifetime_spend)}</div>
    </div>
    <h3 style="margin-bottom:8px">Reservations</h3>
    ${table([{ label: 'Night', key: 'reservation_date' }, { label: 'Venue', key: 'venue' }, { label: 'Table', key: 'table_number' },
             { label: 'Party', key: 'party_size', num: true }, { label: 'Spend', num: true, fmt: (r) => money(r.spend) }, { label: 'Status', fmt: (r) => badge(r.status) }],
            h.reservations, null, 'No reservations')}
    <h3 style="margin:18px 0 8px">Private event inquiries</h3>
    ${table([{ label: 'Date', key: 'requested_date' }, { label: 'Venue', key: 'venue' }, { label: 'Event', fmt: (r) => nice(r.event_type) },
             { label: 'Guests', key: 'headcount', num: true }, { label: 'Status', fmt: (r) => badge(r.status) }], h.inquiries, null, 'No inquiries')}`, true);
}

// =====================================================================
//  Staff
// =====================================================================
const ROLES = ['GENERAL_MANAGER', 'EVENT_MANAGER', 'PROMOTER', 'VIP_HOST', 'BARTENDER', 'SECURITY'];
const staffFilters = { venueId: '', role: '' };

views.staff = async () => {
  setActions(`<button class="primary" onclick="employeeForm()">+ New employee</button>`);
  const all = await venueOptions();
  const rows = await GET('/api/employees' + qs(staffFilters));
  $('#view').innerHTML = `
    <div class="filters">
      <select id="s-venue"><option value="">All venues</option>${all.map(([v, l]) => `<option value="${v}" ${String(v) === staffFilters.venueId ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select>
      <select id="s-role"><option value="">All roles</option>${ROLES.map((r) => `<option value="${r}" ${r === staffFilters.role ? 'selected' : ''}>${nice(r)}</option>`).join('')}</select>
      <span class="muted">${rows.length} employees</span>
    </div>
    ${table([
      { label: 'Name', fmt: (e) => `${esc(e.first_name)} ${esc(e.last_name)}` },
      { label: 'Role', fmt: (e) => `<span class="badge ${e.role === 'GENERAL_MANAGER' ? 'b-gold' : ''}">${nice(e.role)}</span>` },
      { label: 'Venue', key: 'venue_name' },
      { label: 'Reports to', fmt: (e) => esc(e.supervisor_name || '—') },
      { label: 'Email', key: 'email' }, { label: 'Hired', key: 'hire_date' },
      { label: 'Rate', num: true, fmt: (e) => money(e.hourly_rate) + '/h' },
    ], rows, (e) => `${e.role.endsWith('MANAGER') ? `<button class="small" onclick="showTeam(${e.employee_id})">Team</button>` : ''}
                     <button class="small" onclick="employeeForm(${e.employee_id})">Edit</button>
                     <button class="small danger" onclick="confirmDelete('${esc(e.first_name)} ${esc(e.last_name).replace(/'/g, '')}','/api/employees/${e.employee_id}',()=>{clearCache('employees');refresh()})">Delete</button>`)}`;
  $('#s-venue').onchange = (e) => { staffFilters.venueId = e.target.value; refresh(); };
  $('#s-role').onchange = (e) => { staffFilters.role = e.target.value; refresh(); };
};

async function employeeForm(id) {
  const e = id ? await GET(`/api/employees/${id}`) : null;
  const people = (await employees()).filter((x) => x.employee_id !== id).map((x) => [x.employee_id, `${x.first_name} ${x.last_name} (${nice(x.role)})`]);
  formModal({
    title: e ? `Edit ${e.first_name} ${e.last_name}` : 'New employee',
    fields: [
      { name: 'firstName', label: 'First name', required: true }, { name: 'lastName', label: 'Last name', required: true },
      { name: 'email', label: 'Email', type: 'email', required: true }, { name: 'phone', label: 'Phone', required: true },
      { name: 'role', label: 'Role', type: 'select', options: ROLES.map((r) => [r, nice(r)]), required: true },
      { name: 'venueId', label: 'Venue', type: 'select', options: await venueOptions(), required: true, numeric: true },
      { name: 'supervisorId', label: 'Reports to', type: 'select', options: people, numeric: true, blankLabel: 'Nobody' },
      { name: 'hireDate', label: 'Hire date', type: 'date', required: true },
      { name: 'hourlyRate', label: 'Hourly rate ($)', type: 'number', min: 0, step: '0.01', required: true },
    ],
    values: e ? { firstName: e.first_name, lastName: e.last_name, email: e.email, phone: e.phone, role: e.role, venueId: e.venue_id,
                  supervisorId: e.supervisor_id ?? '', hireDate: e.hire_date, hourlyRate: e.hourly_rate } : { hireDate: today() },
    onSubmit: async (v) => {
      if (e) await api('PUT', `/api/employees/${id}`, v); else await api('POST', '/api/employees', v);
      clearCache('employees'); toast(e ? 'Employee updated' : 'Employee added'); refresh();
    },
  });
}

async function showTeam(id) {
  const rows = await GET(`/api/employees/${id}/team`);
  openModal(`${rows[0].first_name} ${rows[0].last_name}'s team`, `
    <p class="muted">Everyone who reports to this person, directly or through someone else (recursive SQL query).</p>
    ${table([
      { label: 'Name', fmt: (r) => `${'&nbsp;&nbsp;&nbsp;&nbsp;'.repeat(r.level)}${r.level ? '↳ ' : ''}${esc(r.first_name)} ${esc(r.last_name)}` },
      { label: 'Role', fmt: (r) => nice(r.role) }, { label: 'Level', key: 'level', num: true },
    ], rows)}`);
}

// =====================================================================
//  Products & suppliers
// =====================================================================
let catCategory = '';

views.catalog = async () => {
  setActions(`<button onclick="supplierForm()">+ New supplier</button><button class="primary" onclick="productForm()">+ New product</button>`);
  const [products, suppliers] = await Promise.all([GET('/api/products' + qs({ category: catCategory })), GET('/api/suppliers')]);
  $('#view').innerHTML = `
    <div class="filters">
      <select id="c-cat"><option value="">All categories</option>${CATEGORIES.map((c) => `<option value="${c}" ${c === catCategory ? 'selected' : ''}>${nice(c)}</option>`).join('')}</select>
      <span class="muted">${products.length} products</span>
    </div>
    ${table([
      { label: 'Product', fmt: (p) => `${esc(p.name)} <span class="muted">${esc(p.brand)}</span>` },
      { label: 'Category', fmt: (p) => nice(p.category) },
      { label: 'Size', num: true, fmt: (p) => p.bottle_size_ml + ' ml' },
      { label: 'Cost', num: true, fmt: (p) => money(p.unit_cost) },
      { label: 'Bottle price', num: true, fmt: (p) => money(p.bottle_price) },
      { label: 'Margin', num: true, fmt: (p) => p.margin_pct + '%' },
      { label: 'On hand (all venues)', key: 'total_on_hand', num: true },
      { label: 'Supplier', key: 'supplier_name' },
    ], products, (p) => `<button class="small" onclick="productForm(${p.product_id})">Edit</button>
                        <button class="small danger" onclick="confirmDelete('${esc(p.name).replace(/'/g, '')}','/api/products/${p.product_id}',()=>{clearCache('products');refresh()})">Delete</button>`)}
    <h3 style="margin:28px 0 12px">Suppliers</h3>
    ${table([
      { label: 'Supplier', key: 'name' }, { label: 'Contact', key: 'contact_name' }, { label: 'Phone', key: 'phone' },
      { label: 'Email', key: 'email' }, { label: 'Products', key: 'products', num: true },
    ], suppliers, (s) => `<button class="small" onclick="supplierForm(${s.supplier_id})">Edit</button>
                         <button class="small danger" onclick="confirmDelete('${esc(s.name).replace(/'/g, '')}','/api/suppliers/${s.supplier_id}',()=>{clearCache('suppliers');refresh()})">Delete</button>`)}`;
  $('#c-cat').onchange = (e) => { catCategory = e.target.value; refresh(); };
};

async function productForm(id) {
  const p = id ? await GET(`/api/products/${id}`) : null;
  formModal({
    title: p ? `Edit ${p.name}` : 'New product',
    fields: [
      { name: 'name', label: 'Name', required: true }, { name: 'brand', label: 'Brand', required: true },
      { name: 'category', label: 'Category', type: 'select', options: CATEGORIES.map((c) => [c, nice(c)]), required: true },
      { name: 'bottleSizeMl', label: 'Bottle size (ml)', type: 'number', min: 1, required: true },
      { name: 'unitCost', label: 'Unit cost ($)', type: 'number', min: 0, step: '0.01', required: true },
      { name: 'bottlePrice', label: 'Bottle-service price ($)', type: 'number', min: 0, step: '0.01', required: true },
      { name: 'supplierId', label: 'Supplier', type: 'select', options: (await suppliersList()).map((s) => [s.supplier_id, s.name]), required: true, numeric: true, full: true },
    ],
    values: p ? { name: p.name, brand: p.brand, category: p.category, bottleSizeMl: p.bottle_size_ml, unitCost: p.unit_cost,
                  bottlePrice: p.bottle_price, supplierId: p.supplier_id } : { bottleSizeMl: 750 },
    onSubmit: async (v) => {
      if (p) await api('PUT', `/api/products/${id}`, v); else await api('POST', '/api/products', v);
      clearCache('products'); toast(p ? 'Product updated' : 'Product added'); refresh();
    },
  });
}

async function supplierForm(id) {
  const s = id ? await GET(`/api/suppliers/${id}`) : null;
  formModal({
    title: s ? `Edit ${s.name}` : 'New supplier',
    fields: [
      { name: 'name', label: 'Company', required: true, full: true }, { name: 'contactName', label: 'Contact name', required: true },
      { name: 'phone', label: 'Phone', required: true }, { name: 'email', label: 'Email', type: 'email', required: true, full: true },
    ],
    values: s ? { name: s.name, contactName: s.contact_name, phone: s.phone, email: s.email } : {},
    onSubmit: async (v) => {
      if (s) await api('PUT', `/api/suppliers/${id}`, v); else await api('POST', '/api/suppliers', v);
      clearCache('suppliers'); toast(s ? 'Supplier updated' : 'Supplier added'); refresh();
    },
  });
}

// =====================================================================
//  Venues & tables
// =====================================================================
views.venues = async () => {
  clearCache('venues');
  const [vs, tables] = await Promise.all([venues(), GET('/api/tables')]);
  setActions(`<button class="primary" onclick="tableForm()">+ New VIP table</button>`);
  $('#view').innerHTML = `<div class="venue-grid">${vs.map((v) => {
    const ts = tables.filter((t) => t.venue_id === v.venue_id);
    return `<div class="card venue-card">
      <div class="type">${nice(v.venue_type)}</div>
      <h3>${esc(v.name)}</h3>
      <dl>
        <dt>Neighborhood</dt><dd>${esc(v.neighborhood)}</dd>
        <dt>Capacity</dt><dd>${v.capacity.toLocaleString()}</dd>
        <dt>General manager</dt><dd>${esc(v.general_manager || '—')}</dd>
        <dt>Staff</dt><dd>${v.staff}</dd>
        <dt>Phone</dt><dd>${esc(v.phone)}</dd>
      </dl>
      ${ts.length ? table([
        { label: 'Table', key: 'table_number' }, { label: 'Section', key: 'section' },
        { label: 'Seats', key: 'seats', num: true }, { label: 'Minimum', num: true, fmt: (t) => money(t.minimum_spend) },
      ], ts, (t) => `<button class="small" onclick="tableForm(${t.table_id})">Edit</button>
                     <button class="small danger" onclick="confirmDelete('Table ${esc(t.table_number)}','/api/tables/${t.table_id}',refresh)">×</button>`)
        : '<p class="muted">No VIP tables at this venue.</p>'}
      <div style="margin-top:12px"><button class="small" onclick="venueForm(${v.venue_id})">Edit venue</button></div>
    </div>`;
  }).join('')}</div>`;
};

async function tableForm(id) {
  const t = id ? await GET(`/api/tables/${id}`) : null;
  formModal({
    title: t ? `Edit table ${t.table_number}` : 'New VIP table',
    fields: [
      { name: 'venueId', label: 'Venue', type: 'select', options: await venueOptions(), required: true, numeric: true },
      { name: 'tableNumber', label: 'Table number', required: true, placeholder: 'e.g. I7' },
      { name: 'section', label: 'Section', required: true },
      { name: 'seats', label: 'Seats', type: 'number', min: 1, required: true },
      { name: 'minimumSpend', label: 'Minimum spend ($)', type: 'number', min: 0, step: '0.01', required: true },
    ],
    values: t ? { venueId: t.venue_id, tableNumber: t.table_number, section: t.section, seats: t.seats, minimumSpend: t.minimum_spend } : {},
    onSubmit: async (v) => {
      if (t) await api('PUT', `/api/tables/${id}`, v); else await api('POST', '/api/tables', v);
      toast(t ? 'Table updated' : 'Table added'); refresh();
    },
  });
}

async function venueForm(id) {
  const v = await GET(`/api/venues/${id}`);
  const gms = (await employees()).filter((e) => e.role === 'GENERAL_MANAGER').map((e) => [e.employee_id, `${e.first_name} ${e.last_name}`]);
  formModal({
    title: `Edit ${v.name}`,
    fields: [
      { name: 'name', label: 'Name', required: true },
      { name: 'venueType', label: 'Type', type: 'select', options: ['NIGHTCLUB', 'RESTAURANT', 'EVENT_SPACE'].map((t) => [t, nice(t)]), required: true },
      { name: 'neighborhood', label: 'Neighborhood', required: true },
      { name: 'capacity', label: 'Capacity', type: 'number', min: 1, required: true },
      { name: 'phone', label: 'Phone', required: true }, { name: 'website', label: 'Website' },
      { name: 'generalManagerId', label: 'General manager', type: 'select', options: gms, numeric: true, full: true },
    ],
    values: { name: v.name, venueType: v.venue_type, neighborhood: v.neighborhood, capacity: v.capacity, phone: v.phone,
              website: v.website, generalManagerId: v.general_manager_id ?? '' },
    onSubmit: async (vals) => { await api('PUT', `/api/venues/${id}`, vals); clearCache('venues'); toast('Venue updated'); refresh(); },
  });
}

// =====================================================================
//  Reports
// =====================================================================
const REPORTS = [
  { path: 'promoters', title: 'Promoter leaderboard', concept: 'Derived tables + outer join', sub: 'Completed reservations, guests brought in and bottle revenue per promoter',
    cols: [{ label: 'Promoter', key: 'promoter' }, { label: 'Venue', key: 'venue' }, { label: 'Reservations', key: 'reservations', num: true },
           { label: 'Guests', key: 'guests_brought', num: true }, { label: 'Bottle revenue', num: true, fmt: (r) => money(r.bottle_revenue) }] },
  { path: 'top-bottles', title: 'Top 3 bottles per venue', concept: 'Window function RANK()', sub: 'Ranked by bottle-service revenue',
    cols: [{ label: 'Venue', key: 'venue' }, { label: '#', key: 'venue_rank', num: true }, { label: 'Bottle', key: 'product' },
           { label: 'Sold', key: 'bottles_sold', num: true }, { label: 'Revenue', num: true, fmt: (r) => money(r.revenue) }] },
  { path: 'margin', title: 'Bottle-service margin by venue', concept: 'Aggregates across 5 joins', sub: 'Revenue vs. what the bottles cost us',
    cols: [{ label: 'Venue', key: 'venue' }, { label: 'Revenue', num: true, fmt: (r) => money(r.revenue) },
           { label: 'Cost', num: true, fmt: (r) => money(r.cost) }, { label: 'Margin', num: true, fmt: (r) => r.margin_pct + '%' }] },
  { path: 'top-guests', title: 'Top spenders & tier suggestions', concept: 'GROUP BY + HAVING + CASE', sub: 'Guests with $1,000+ in completed bottle service. Tiers: Silver $1,000, Gold $2,500, Platinum $5,000',
    cols: [{ label: 'Guest', key: 'guest' }, { label: 'Current tier', fmt: (r) => badge(r.vip_tier) }, { label: 'Visits', key: 'visits', num: true },
           { label: 'Spend', num: true, fmt: (r) => money(r.total_spend) },
           { label: 'Suggested', fmt: (r) => r.suggested_tier !== r.vip_tier ? badge(r.suggested_tier) : '<span class="muted">same</span>' }] },
  { path: 'under-minimum', title: 'Tables that missed their minimum', concept: 'LEFT JOIN + HAVING vs. another table', sub: 'Completed reservations whose bottle spend was under the table minimum',
    cols: [{ label: 'Night', key: 'reservation_date' }, { label: 'Venue', key: 'venue' }, { label: 'Table', key: 'table_number' }, { label: 'Guest', key: 'guest' },
           { label: 'Minimum', num: true, fmt: (r) => money(r.minimum_spend) }, { label: 'Spent', num: true, fmt: (r) => money(r.spent) },
           { label: 'Short by', num: true, fmt: (r) => `<span style="color:var(--red)">${money(r.shortfall)}</span>` }] },
  { path: 'event-pipeline', title: 'Private event pipeline', concept: 'Conditional aggregation', sub: 'Inquiries by stage for every venue',
    cols: [{ label: 'Venue', key: 'venue' }, { label: 'New', key: 'new_inquiries', num: true }, { label: 'Contacted', key: 'contacted', num: true },
           { label: 'Quoted', key: 'quoted', num: true }, { label: 'Booked', key: 'booked', num: true }, { label: 'Declined', key: 'declined', num: true },
           { label: 'Booked value', num: true, fmt: (r) => money(r.booked_value) }] },
  { path: 'all-club-guests', title: 'Guests who have booked at every nightclub', concept: 'Relational division (double NOT EXISTS)', sub: 'Icon, Venu and Hava regulars',
    cols: [{ label: 'Guest', key: 'guest' }, { label: 'Tier', fmt: (r) => badge(r.vip_tier) }, { label: 'Email', key: 'email' }] },
];

views.reports = async () => {
  const data = await Promise.all(REPORTS.map((r) => GET('/api/reports/' + r.path)));
  $('#view').innerHTML = REPORTS.map((r, i) => `
    <div class="card">
      <div class="card-head"><div><h3>${esc(r.title)}</h3><div class="sub">${esc(r.sub)} · <code>GET /api/reports/${r.path}</code></div></div>
        <span class="concept">${esc(r.concept)}</span></div>
      ${table(r.cols, data[i], null, 'No rows')}
    </div>`).join('');
};

// =====================================================================
show(location.hash.slice(1) || 'dashboard');
