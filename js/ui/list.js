// List screen: one month at a time, grouped by day, with search and filters.
// Tap a row to edit it, push it right to choose its category, left (or long-press, or right-click) to delete it.
import { db, live, liveRows } from '../db.js';
import { flows, paise, refundsOf } from '../accounts.js';
import { ALL, KINDS, NONE, filterOf, totalOf } from '../filter.js';
import { openEditor, changeCategory, deleteEntry } from './add.js';
import { forward, goBack } from './nav.js';
import { swipeable } from './swipe.js';
import { h, $, mount, money, fromPaise, monthKey, shiftMonth, monthLabel, dayLabel, shortDate, entriesLabel } from './dom.js';

// days: { from, to, label } instead of a month. linked: you came here from a total on another screen
const state = { month: monthKey(), days: null, linked: false, ...ALL };

// From a total to its entries. Back leads to the total again, with the list as it was before.
export function seeEntries(filter, { month = state.month, days = null } = {}) {
  const was = { ...state };
  Object.assign(state, ALL, { month, days, linked: true }, filter);
  return forward('list', () => Object.assign(state, was));
}

// The bar at the bottom starts afresh after that
export function plainList() {
  if (state.linked) Object.assign(state, ALL, { month: monthKey(), days: null, linked: false });
}

export async function monthRows(month) {
  return live(await db.transactions.where('occurred_on').between(`${month}-01`, `${month}-31`, true, true).toArray());
}

// "Fully refunded", "₹500.00 refunded", or for a refund the purchase it belongs to
function refundNote(t, { back, purchase }) {
  const p = purchase.get(t.id), came = back.get(t.id);
  if (p) return `For ${fromPaise(paise(p.amount))} on ${shortDate(p.occurred_on)}`;
  return came ? came >= paise(t.amount) ? 'Fully refunded' : `${fromPaise(came)} refunded` : null;
}

export async function showList() {
  const root = $('#view-list');
  // Every entry, because a refund can come in another month than its purchase
  const [every, categories, methods] = await Promise.all(['transactions', 'categories', 'payment_methods'].map(liveRows));
  const { days } = state;
  const rows = every.filter(t => days ? t.occurred_on >= days.from && t.occurred_on <= days.to : t.occurred_on.startsWith(state.month));
  const cat = new Map(categories.map(c => [c.id, c]));
  const pm = new Map(methods.map(m => [m.id, m]));
  const refunds = refundsOf(every, id => cat.get(id));

  const account = pm.get(state.account);
  // A category that was deleted since counts as none
  const without = rows.filter(t => !cat.has(t.category_id));
  const shown = rows.filter(filterOf(state, { categories, methods }))
    .sort((a, b) => b.occurred_on.localeCompare(a.occurred_on) || (b.created_at || '').localeCompare(a.created_at || ''));

  const total = rows => flows(rows, id => cat.get(id));
  const sums = total(shown);
  const moved = [['out', sums.billOut + sums.movedOut], ['in', sums.billIn + sums.movedIn]].filter(([, p]) => p).map(([way, p]) => `${fromPaise(p)} ${way}`);
  const kind = KINDS[state.kind];
  // What stands above the list, and for each day: the sum you tapped, or what you spent
  const sumOf = s => !kind ? fromPaise(s.spent) : kind.both ? [[s.billOut + s.movedOut, 'out'], [s.billIn + s.movedIn, 'in']].filter(([p]) => p).map(([p, way]) => `${fromPaise(p)} ${way}`).join(' · ') : fromPaise(totalOf(state.kind, s));
  const byDay = Object.groupBy(shown, t => t.occurred_on);
  const merchant = state.merchant && (state.merchant === NONE ? 'No merchant' : every.find(t => t.merchant_key === state.merchant)?.merchant ?? state.merchant);
  const title = [kind?.label, state.category && (cat.get(state.category)?.name ?? 'No category'), merchant, state.tag && `#${state.tag}`,
    state.method && (pm.get(state.method)?.name ?? 'No payment method'), account?.name].filter(Boolean).join(' · ') || 'Entries';

  const set = (k, v) => { state[k] = v; showList(); };
  const select = (key, items, blank) => h('select', { class: 'chip-select', onchange: e => set(key, e.target.value) },
    h('option', { value: '' }, blank),
    items.map(i => h('option', { value: i.id, selected: state[key] === i.id }, i.name)));
  const see = kind => seeEntries({ ...Object.fromEntries(Object.keys(ALL).map(k => [k, state[k]])), kind }, { month: state.month, days });
  const received = totalOf('received', sums);
  const chip = (label, on, run) => h('button', { class: `chip ${on ? 'on' : ''}`, 'aria-pressed': String(!!on), onclick: run }, label);

  const search = h('input', { type: 'search', placeholder: 'Search merchant, notes, tags', value: state.q,
                              oninput: e => { state.q = e.target.value; clearTimeout(search.t); search.t = setTimeout(showList, 250); } });

  mount(root,
    state.linked && h('div', { class: 'page-title' }, h('button', { 'aria-label': 'Back', onclick: goBack }, '‹'), h('h2', {}, title)),
    days ? h('div', { class: 'month-bar' }, h('strong', { class: 'days' }, days.label), chip('Show by month', false, () => { state.days = null; showList(); }))
      : h('div', { class: 'month-bar' },
        h('button', { 'aria-label': 'Previous month', onclick: () => set('month', shiftMonth(state.month, -1)) }, '‹'),
        h('strong', {}, monthLabel(state.month)),
        h('button', { 'aria-label': 'Next month', onclick: () => set('month', shiftMonth(state.month, 1)) }, '›')),
    search,
    h('div', { class: 'chips' },
      account && chip(`${account.name} ×`, true, () => set('account', '')),
      merchant && chip(`${merchant} ×`, true, () => set('merchant', '')),
      state.tag && chip(`#${state.tag} ×`, true, () => set('tag', '')),
      kind ? chip(`${kind.label} ×`, true, () => set('kind', '')) : select('kind', Object.entries(KINDS).map(([id, k]) => ({ id, name: k.label })), 'All kinds'),
      (without.length > 0 || state.category === NONE) &&
        chip(`No category (${without.length})`, state.category === NONE, () => set('category', state.category === NONE ? '' : NONE)),
      select('category', [{ id: NONE, name: 'No category' }, ...categories.sort((a, b) => a.name.localeCompare(b.name))], 'All categories'),
      select('method', [{ id: NONE, name: 'No payment method' }, ...methods.filter(m => !m.archived || m.id === state.method)], 'All methods'),
      ['', 'debit', 'credit'].map(v => chip({ '': 'All', debit: 'Debit', credit: 'Credit' }[v], state.direction === v, () => set('direction', v)))),
    // A kind that you chose says what it adds up to. All of them: each sum leads to its entries
    kind ? h('div', { class: 'summary' }, h('strong', { class: 'summary-sum' }, sumOf(sums) || fromPaise(0)), ` · ${entriesLabel(shown.length)}`, h('p', {}, kind.note))
      : h('div', { class: 'summary links' },
        h('button', { onclick: () => see('spent') }, `Spent ${fromPaise(sums.spent)}`), h('button', { onclick: () => see('received') }, `Received ${fromPaise(received)}`),
        h('span', {}, entriesLabel(shown.length)),
        moved.length > 0 && h('button', { onclick: () => see('own') }, `Not counted: card bills and transfers, ${moved.join(', ')}`)),
    shown.length ? h('p', { class: 'muted hint' }, 'Swipe right to change the category, left to delete.') : null,
    shown.length ? null : h('p', { class: 'empty' }, rows.length ? 'Nothing matches these filters.' : days ? 'No entries in this time.' : 'No entries this month yet.'),
    Object.entries(byDay).map(([day, txs]) => h('section', { class: 'day' },
      h('div', { class: 'day-head' }, h('span', {}, dayLabel(day)),
        h('span', {}, sumOf(total(txs)))),
      txs.map(t => row(t, cat.get(t.category_id), pm.get(t.payment_method_id), refundNote(t, refunds))))));

  if (state.q) { search.focus(); search.setSelectionRange(search.value.length, search.value.length); }
}

function row(t, c, m, note) {
  let timer = null, longPressed = false;
  const del = () => deleteEntry(t);          // no question first: the message that follows has Undo
  const el = h('button', {
    class: `tx ${t.direction}`,
    onswiping: () => clearTimeout(timer),
    onpointerdown: () => { longPressed = false; timer = setTimeout(() => { longPressed = true; del(); }, 550); },
    onpointerup: () => clearTimeout(timer),
    onpointerleave: () => clearTimeout(timer),
    onpointercancel: () => clearTimeout(timer),
    oncontextmenu: e => { e.preventDefault(); clearTimeout(timer); if (!longPressed) del(); },
    onclick: () => { if (!longPressed) openEditor(t); },
  },
    h('span', { class: 'tx-main' },
      h('span', { class: 'tx-title' }, t.merchant || c?.name || 'Entry'),
      h('span', { class: 'tx-sub' }, [c?.name || 'No category', m?.name].filter(Boolean).join(' · ')),
      note && h('span', { class: 'tx-sub came' }, note)),
    h('span', { class: 'tx-amt' }, (t.direction === 'credit' ? '+' : '') + money(t.amount)));
  return swipeable(el, { right: { label: 'Category', run: () => changeCategory(t) }, left: { label: 'Delete', className: 'bad', run: del } });
}
