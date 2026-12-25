// Accounts screen: what you have, what you owe, and for each account what came in and went out in a month. Cards have a screen of their own.
import { overview, sideOf } from '../accounts.js';
import { h, $, mount, fromPaise, today, monthKey, shiftMonth, monthLabel, dayLabel, sumLine, entriesLabel } from './dom.js';
import { typeLabel, editMethod } from './pickers.js';
import { cardData, dueSection, limitBar, owed } from './reminders.js';
import { mergeAccounts } from './tidy.js';
import { seeEntries } from './list.js';
import { forward, goBack } from './nav.js';
import { seeCard, allCards } from './cards.js';
import { filterOf } from '../filter.js';
import { accountSums } from '../stats.js';

const state = { account: null, month: monthKey() };   // account: the id of the one that is open

async function load(month) {
  const { methods, categories, rows, due, cards, totals } = await cardData();
  return { methods, categories, due, cards, ...overview({ methods, categories, rows, month, today: today(), cards, promised: totals.promised }) };
}

export async function showAccounts() {
  const root = $('#view-accounts');
  const o = await load(state.account ? state.month : monthKey());
  const open = o.accounts.find(a => a.account.id === state.account);
  if (!open) state.account = null;
  mount(root, open ? one(open, o) : all(o));
}

const edit = async m => { if (await editMethod(m)) showAccounts(); };
const enter = id => { const was = { ...state }; Object.assign(state, { account: id, month: monthKey() }); forward('accounts', () => Object.assign(state, was)); };
export const seeAccount = enter;
const toCards = () => { allCards(); return forward('cards'); };

function all(o) {
  const live = o.accounts.filter(a => !a.account.archived);
  const some = side => live.filter(a => a.side === side);
  const [have, neither] = [some('have'), some(null)];
  return [
    h('div', { class: 'tiles sums' },
      h('div', { class: 'tile' }, h('span', { class: 'tile-label' }, 'Money you have'), h('strong', { class: 'tile-value' }, o.have == null ? '—' : fromPaise(o.have))),
      h('button', { type: 'button', class: 'tile', onclick: toCards }, h('span', { class: 'tile-label' }, 'You owe', h('span', { class: 'go', 'aria-hidden': 'true' }, '›')), h('strong', { class: 'tile-value' }, o.owe == null ? '—' : owed(o.owe)))),
    o.have == null && o.owe == null && h('p', { class: 'muted' }, 'Enter what each account has, and what you owe on each card, once. The app then keeps count with every entry.'),
    dueSection(o.due, showAccounts),
    group('Accounts, wallets and cash', have),
    group('Cards and UPI without an account', neither, 'Say which account they take money from, and its balance stays right.'),
    h('button', { onclick: () => edit({ type: 'bank_account' }) }, '+ Add account'),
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
    a.side && h('span', { class: `tx-amt ${a.balance == null ? 'todo' : ''}` }, a.balance == null ? 'Enter balance' : fromPaise(a.balance)));
}

function one(a, { methods, categories, cards }) {
  const { account } = a;
  const card = a.side === 'owe';
  const others = methods.filter(x => x.id !== account.id && sideOf(x) === a.side && !x.archived);
  const linked = methods.filter(x => x.pays_from === account.id && x.id !== account.id).map(x => x.name);
  const source = methods.find(x => x.id === account.pays_from)?.name;
  const go = by => { state.month = shiftMonth(state.month, by); showAccounts(); };
  const ofMonth = a.entries.filter(t => t.occurred_on.startsWith(state.month));
  const count = filter => entriesLabel(ofMonth.filter(filterOf(filter, { categories, methods })).length);
  return [
    h('div', { class: 'page-title' },
      h('button', { 'aria-label': 'Back to all accounts', onclick: goBack }, '‹'),
      h('h2', {}, account.name), h('button', { onclick: () => edit(account) }, 'Edit')),
    h('section', { class: 'card' },
      h('p', { class: 'muted' }, [typeLabel(account), account.bank, account.last4, account.archived && 'archived'].filter(Boolean).join(' · ')),
      a.side && (a.balance == null
        ? h('button', { class: 'primary', onclick: () => edit(account) }, card ? 'Enter what you owe' : 'Enter the balance')
        : h('p', { class: 'big' }, h('span', { class: 'tile-label' }, card ? 'You owe' : 'Balance'), h('strong', {}, card ? owed(a.balance) : fromPaise(a.balance)))),
      a.said && !card && h('p', { class: 'muted' }, `From the bank’s message of ${dayLabel(a.said)}, and every entry after it.`),
      card && limitBar(cards.find(c => c.card.id === account.id) ?? {}),
      card && h('button', { onclick: () => seeCard(account.id) }, 'Its bills'),
      linked.length > 0 && h('p', { class: 'muted' }, `Also has what you pay with ${linked.join(', ')}.`),
      !a.side && h('p', { class: 'muted' }, source ? `Takes money from ${source}.` : 'Set under Edit which account it takes money from.')),
    h('div', { class: 'month-bar' },
      h('button', { 'aria-label': 'Previous month', onclick: () => go(-1) }, '‹'),
      h('strong', {}, monthLabel(state.month)),
      h('button', { 'aria-label': 'Next month', onclick: () => go(1) }, '›')),
    h('section', { class: 'card' },
      accountSums(a).map(l => sumLine({ label: l.label, value: (l.came ? '+' : '') + fromPaise(l.paise), note: count(l.filter), cls: l.came ? 'came' : l.filter.kind === 'net' ? 'total' : '',
        see: () => seeEntries(l.filter, { month: state.month }) })),
      h('button', { onclick: () => seeEntries({ account: account.id }, { month: state.month }) }, 'See all entries')),
    others.length > 0 && h('section', { class: 'card' },
      h('h3', {}, 'The same account twice?'),
      h('p', { class: 'muted' }, 'Move everything here into another one. It learns the number of this one, so its next SMS finds it.'),
      h('button', { onclick: async () => { const id = await mergeAccounts(account, others); if (id) enter(id); } }, 'Merge into…')),
  ];
}
