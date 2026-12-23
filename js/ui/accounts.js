// Accounts screen: what you have, what you owe, and for each account what came in and went out in a month.
import { liveRows } from '../db.js';
import { overview, sideOf } from '../accounts.js';
import { h, $, mount, fromPaise, today, monthKey, shiftMonth, monthLabel, dayLabel } from './dom.js';
import { TYPES, editMethod } from './pickers.js';
import { dueList, dueSection, dueNote, toPay } from './reminders.js';
import { mergeAccounts } from './tidy.js';
import { seeAccount } from './list.js';

const state = { account: null, month: monthKey() };   // account: the id of the one that is open

async function load(month) {
  const [methods, categories, rows] = await Promise.all(['payment_methods', 'categories', 'transactions'].map(liveRows));
  const due = await dueList({ transactions: rows, payment_methods: methods, categories });
  return { methods, due, ...overview({ methods, categories, rows, month, today: today() }) };
}

export async function showAccounts() {
  const root = $('#view-accounts');
  const o = await load(state.account ? state.month : monthKey());
  const open = o.accounts.find(a => a.account.id === state.account);
  if (!open) state.account = null;
  mount(root, open ? one(open, o.methods, o.due) : all(o));
}

const edit = async m => { if (await editMethod(m)) showAccounts(); };
const enter = id => { state.account = id; state.month = monthKey(); showAccounts(); scrollTo(0, 0); };
// "Paid too much" on a card is money you have there, which a minus sign alone does not say
const owed = p => p < 0 ? `${fromPaise(-p)} in your favour` : fromPaise(p);

function all(o) {
  const live = o.accounts.filter(a => !a.account.archived);
  const some = side => live.filter(a => a.side === side);
  const [have, owe, neither] = [some('have'), some('owe'), some(null)];
  return [
    h('div', { class: 'tiles sums' },
      h('div', { class: 'tile' }, h('span', { class: 'tile-label' }, 'Money you have'), h('strong', { class: 'tile-value' }, o.have == null ? '—' : fromPaise(o.have))),
      h('div', { class: 'tile' }, h('span', { class: 'tile-label' }, 'You owe'), h('strong', { class: 'tile-value' }, o.owe == null ? '—' : owed(o.owe)))),
    o.have == null && o.owe == null && h('p', { class: 'muted' }, 'Enter what each account has, and what you owe on each card, once. The app then keeps count with every entry.'),
    dueSection(o.due, showAccounts),
    group('Accounts, wallets and cash', have),
    group('Credit cards', owe),
    group('Cards and UPI without an account', neither, 'Say which account they take money from, and its balance stays right.'),
    h('button', { onclick: () => edit({ type: have.length ? 'credit_card' : 'bank_account' }) }, '+ Add account or card'),
  ];
}

const group = (title, items, note) => items.length ? h('section', { class: 'card accounts' },
  h('h3', {}, title), note && h('p', { class: 'muted' }, note), items.map(line)) : null;

function line(a) {
  const { in: came, out } = a.month;
  return h('button', { type: 'button', class: 'account', onclick: () => enter(a.account.id) },
    h('span', { class: 'tx-main' },
      h('span', { class: 'tx-title' }, a.account.name),
      h('span', { class: 'tx-sub' }, came || out ? 'This month: ' + [out && `out ${fromPaise(out)}`, came && `in ${fromPaise(came)}`].filter(Boolean).join(' · ') : 'Nothing this month')),
    a.side && h('span', { class: `tx-amt ${a.balance == null ? 'todo' : ''}` }, a.balance == null ? 'Enter balance' : a.side === 'owe' ? owed(a.balance) : fromPaise(a.balance)),
    limit(a));
}

function limit(a) {
  if (a.left == null) return null;
  const whole = a.left + a.balance, used = whole ? Math.min(100, Math.max(0, (a.balance / whole) * 100)) : 0;
  return h('span', { class: 'limit' },
    h('span', { class: 'bar' }, h('span', { class: `bar-fill ${used >= 80 ? 'high' : ''}`, style: `width:${used}%` })),
    h('small', {}, a.left < 0 ? `${fromPaise(-a.left)} over the limit of ${fromPaise(whole)}` : `${fromPaise(a.left)} left of ${fromPaise(whole)}`));
}

function one(a, methods, due) {
  const { account, month: m } = a;
  const bills = due.filter(c => c.state !== 'paid' && c.reminder.kind === 'card' && c.account?.id === account.id);
  const card = a.side === 'owe';
  const others = methods.filter(x => x.id !== account.id && sideOf(x) === a.side && !x.archived);
  const linked = methods.filter(x => x.pays_from === account.id && x.id !== account.id).map(x => x.name);
  const source = methods.find(x => x.id === account.pays_from)?.name;
  const go = by => { state.month = shiftMonth(state.month, by); showAccounts(); };
  const rows = [                                  // [label, sum, came in?]
    ['Spent', m.spent, false], ['Income', m.income, true], ['From people', m.people, true], ['Refunds', m.refund, true], ['Cashback', m.cashback, true],
    [card ? 'Bills you paid' : 'Card bills received', m.billIn, true], [card ? 'Card bills paid from it' : 'Card bills', m.billOut, false],
    ['Transfers in', m.movedIn, true], ['Transfers out', m.movedOut, false],
  ].filter(([label, sum]) => sum || label === 'Spent');
  return [
    h('div', { class: 'page-title' },
      h('button', { 'aria-label': 'Back to all accounts', onclick: () => { state.account = null; showAccounts(); } }, '‹'),
      h('h2', {}, account.name), h('button', { onclick: () => edit(account) }, 'Edit')),
    h('section', { class: 'card' },
      h('p', { class: 'muted' }, [TYPES.find(([t]) => t === account.type)?.[1], account.bank, account.last4, account.archived && 'archived'].filter(Boolean).join(' · ')),
      a.side && (a.balance == null
        ? h('button', { class: 'primary', onclick: () => edit(account) }, card ? 'Enter what you owe' : 'Enter the balance')
        : h('p', { class: 'big' }, h('span', { class: 'tile-label' }, card ? 'You owe' : 'Balance'), h('strong', {}, card ? owed(a.balance) : fromPaise(a.balance)))),
      a.said && h('p', { class: 'muted' }, `From the bank’s message of ${dayLabel(a.said)}, and every entry after it.`),
      limit(a),
      bills.map(c => h('p', { class: c.overdue ? 'error' : '' }, `Bill of ${fromPaise(toPay(c))}: ${dueNote(c).replace(/^./, x => x.toLowerCase())}`)),
      a.cycle && h('p', {}, `${fromPaise(a.cycle.spent)} spent since the last bill. The next one is made on ${dayLabel(a.cycle.bill)}.`),
      card && (account.credit_limit == null || !account.bill_day) && h('p', { class: 'muted' }, 'Add the limit and the bill day under Edit, to see what is left and what the next bill will be.'),
      linked.length > 0 && h('p', { class: 'muted' }, `Also has what you pay with ${linked.join(', ')}.`),
      !a.side && h('p', { class: 'muted' }, source ? `Takes money from ${source}.` : 'Set under Edit which account it takes money from.')),
    h('div', { class: 'month-bar' },
      h('button', { 'aria-label': 'Previous month', onclick: () => go(-1) }, '‹'),
      h('strong', {}, monthLabel(state.month)),
      h('button', { 'aria-label': 'Next month', onclick: () => go(1) }, '›')),
    h('section', { class: 'card' },
      h('dl', { class: 'sums-list' }, rows.map(([label, sum, came]) => [h('dt', {}, label), h('dd', { class: came ? 'came' : '' }, (came ? '+' : '') + fromPaise(sum))]),
        m.refund + m.cashback > 0 && [h('dt', { class: 'total' }, 'Spent after refunds and cashback'), h('dd', { class: 'total' }, fromPaise(m.spent - m.refund - m.cashback))]),
      h('button', { onclick: () => seeAccount(account, state.month) }, 'See the entries')),
    others.length > 0 && h('section', { class: 'card' },
      h('h3', {}, 'The same account twice?'),
      h('p', { class: 'muted' }, 'Move everything here into another one. It learns the number of this one, so its next SMS finds it.'),
      h('button', { onclick: async () => { const id = await mergeAccounts(account, others); if (id) enter(id); } }, 'Merge into…')),
  ];
}
