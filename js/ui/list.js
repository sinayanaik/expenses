// List screen: one month at a time, grouped by day, with search and filters.
// Tap a row to edit it, push it right to choose its category, left (or long-press, or right-click) to delete it.
import { db, live, liveRows } from '../db.js';
import { entriesOf, flows, paise, refundsOf } from '../accounts.js';
import { openEditor, changeCategory, deleteEntry } from './add.js';
import { swipeable } from './swipe.js';
import { h, $, mount, money, fromPaise, monthKey, shiftMonth, monthLabel, dayLabel, shortDate } from './dom.js';

const NONE = 'none';                         // in place of a category id: entries that have none
const ALL = { q: '', category: '', method: '', direction: '', account: '' };
const state = { month: monthKey(), ...ALL };

// From the Accounts screen: its entries in that month, also those of the cards that take money from it
export function seeAccount(account, month) {
  Object.assign(state, ALL, { month, account: account.id });
  dispatchEvent(new CustomEvent('go', { detail: 'list' }));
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
  const rows = every.filter(t => t.occurred_on.startsWith(state.month));
  const cat = new Map(categories.map(c => [c.id, c]));
  const pm = new Map(methods.map(m => [m.id, m]));
  const refunds = refundsOf(every, id => cat.get(id));

  const q = state.q.toLowerCase();
  const account = pm.get(state.account);
  // A category that was deleted since counts as none
  const without = rows.filter(t => !cat.has(t.category_id));
  const shown = (account ? entriesOf(account, methods, rows) : rows)
    .filter(t => !state.category || (state.category === NONE ? !cat.has(t.category_id) : t.category_id === state.category))
    .filter(t => !state.method || t.payment_method_id === state.method)
    .filter(t => !state.direction || t.direction === state.direction)
    .filter(t => !q || [t.merchant, t.notes, cat.get(t.category_id)?.name, pm.get(t.payment_method_id)?.name, ...(t.tags || [])]
      .some(s => s && s.toLowerCase().includes(q)))
    .sort((a, b) => b.occurred_on.localeCompare(a.occurred_on) || (b.created_at || '').localeCompare(a.created_at || ''));

  const total = rows => flows(rows, id => cat.get(id));
  const sums = total(shown);
  const moved = [['out', sums.billOut + sums.movedOut], ['in', sums.billIn + sums.movedIn]].filter(([, p]) => p).map(([way, p]) => `${fromPaise(p)} ${way}`);
  const days = Object.groupBy(shown, t => t.occurred_on);

  const set = (k, v) => { state[k] = v; showList(); };
  const select = (key, items, blank) => h('select', { class: 'chip-select', onchange: e => set(key, e.target.value) },
    h('option', { value: '' }, blank),
    items.map(i => h('option', { value: i.id, selected: state[key] === i.id }, i.name)));
  const chip = (label, on, run) => h('button', { class: `chip ${on ? 'on' : ''}`, 'aria-pressed': String(!!on), onclick: run }, label);

  const search = h('input', { type: 'search', placeholder: 'Search merchant, notes, tags', value: state.q,
                              oninput: e => { state.q = e.target.value; clearTimeout(search.t); search.t = setTimeout(showList, 250); } });

  mount(root,
    h('div', { class: 'month-bar' },
      h('button', { 'aria-label': 'Previous month', onclick: () => set('month', shiftMonth(state.month, -1)) }, '‹'),
      h('strong', {}, monthLabel(state.month)),
      h('button', { 'aria-label': 'Next month', onclick: () => set('month', shiftMonth(state.month, 1)) }, '›')),
    search,
    h('div', { class: 'chips' },
      account && chip(`${account.name} ×`, true, () => set('account', '')),
      (without.length > 0 || state.category === NONE) &&
        chip(`No category (${without.length})`, state.category === NONE, () => set('category', state.category === NONE ? '' : NONE)),
      select('category', [{ id: NONE, name: 'No category' }, ...categories.sort((a, b) => a.name.localeCompare(b.name))], 'All categories'),
      select('method', methods.filter(m => !m.archived), 'All methods'),
      ['', 'debit', 'credit'].map(v => chip({ '': 'All', debit: 'Debit', credit: 'Credit' }[v], state.direction === v, () => set('direction', v)))),
    h('p', { class: 'summary' }, `Spent ${fromPaise(sums.spent)} · Received ${fromPaise(sums.income + sums.people + sums.refund + sums.cashback)} · ${shown.length} ${shown.length === 1 ? 'entry' : 'entries'}`,
      moved.length > 0 && h('br'), moved.length > 0 && `Not counted: card bills and transfers, ${moved.join(', ')}`),
    shown.length ? h('p', { class: 'muted hint' }, 'Swipe right to change the category, left to delete.') : null,
    shown.length ? null : h('p', { class: 'empty' }, rows.length ? 'Nothing matches these filters.' : 'No entries this month yet.'),
    Object.entries(days).map(([day, txs]) => h('section', { class: 'day' },
      h('div', { class: 'day-head' }, h('span', {}, dayLabel(day)),
        h('span', {}, fromPaise(total(txs).spent))),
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
