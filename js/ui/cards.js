// Credit screen: everything you owe. What is to be paid now, what you owe on each card, every bill and whether it adds up, and rent, loans and the others
// from ./commitments.js. The rules are in js/cards.js and js/commitments.js.
import { statsOf, accountSums } from '../stats.js';
import { filterOf } from '../filter.js';
import { paise } from '../accounts.js';
import { addDays, daysBetween } from '../reminders.js';
import { KINDS } from '../commitments.js';
import { h, $, mount, fromPaise, today, shortDate, shortMonth, entriesLabel, plural, sumLine, toast } from './dom.js';
import { undo } from '../db.js';
import { cardData, billState, dueRow, limitBar, owed, askBill, askPayment, removeBill, toPay, isOpen, markPaid } from './reminders.js';
import { commitmentLine, commitmentPage, standing, addCredit } from './commitments.js';
import { gapLine, gapPage, gapSection, cardGap, firstBill, sinceJumps } from './gaps.js';
import { editMethod } from './pickers.js';
import { seeEntries } from './list.js';
import { seeAccount } from './accounts.js';
import { forward, goBack } from './nav.js';

const state = { card: null, bill: null, commitment: null, gaps: false, month: null };       // the ids of what is open, whether it is the list of what is not accounted for, and the month that you tapped in the chart
const FAR = '9999-12-31', A_YEAR = 365, COLUMNS = 12;

export async function showCards() {
  const root = $('#view-cards'), all = await cardData();
  const card = all.cards.find(c => c.card.id === state.card), bill = card?.bills.find(b => b.reminder.id === state.bill);
  const commitment = all.commitments.find(s => s.commitment.id === state.commitment);
  if (!card) state.card = null;
  if (!bill) state.bill = null;
  if (!commitment) state.commitment = null;
  mount(root, commitment ? commitmentPage(commitment, all) : bill ? billPage(bill, card, all) : card ? cardPage(card, all) : state.gaps ? gapPage(all) : overview(all));
}

const NOTHING = { card: null, bill: null, commitment: null, gaps: false };
const enter = next => { const was = { ...state }; Object.assign(state, NOTHING, next); return forward('cards', () => Object.assign(state, was)); };
export const seeCard = id => enter({ card: id });
export const seeBill = b => enter({ card: b.account.id, bill: b.reminder.id });
export const seeCommitment = id => enter({ commitment: id });
// The bar at the bottom starts afresh
export const allCards = () => Object.assign(state, NOTHING);

const edit = async m => { if (await editMethod(m)) showCards(); };
// A step that you can take back: it gives what undo() needs, or null when you changed your mind
export const step = async (text, run) => {
  const steps = await run;
  await showCards();
  if (Array.isArray(steps)) toast(text, { undo: async () => { await undo(steps); await showCards(); } });
};

// ---- Everything --------------------------------------------------------------------

const GROUPS = Object.keys(KINDS);

function overview({ cards, commitments, due, totals: t }) {
  const now = cards.filter(c => !c.card.archived);
  const strangers = due.filter(b => b.reminder.kind === 'card' && !b.card);
  const add = () => step('Added', addCredit());
  if (!cards.length && !strangers.length && !commitments.length) return [
    h('section', { class: 'card' }, h('h3', {}, 'What you owe'),
      h('p', {}, 'Add your credit cards, rent, loans, or money you borrowed. Then you see here what is to be paid and when, and what you owe in all.'),
      h('div', { class: 'actions' }, h('button', { onclick: () => edit({ type: 'credit_card' }) }, 'Add a credit card'), h('button', { class: 'primary', onclick: add }, 'Add something else')))];
  const [later, own] = [true, false].map(yes => cards.filter(c => !!c.card.pay_later === yes)), open = commitments.filter(s => !s.finished), settled = commitments.filter(s => s.finished);
  const notes = {
    due: [t.bills ? plural(t.bills, 'bill', 'bills') : 'Nothing to pay', t.overdue && `${t.overdue} overdue`, t.noAmount && `${t.noAmount} without an amount`].filter(Boolean).join(' · '),
    minimum: t.noMinimum ? `not known for ${plural(t.noMinimum, 'bill', 'bills')}` : t.cardBills ? 'pay all of it to pay no interest' : 'Nothing to pay',
    owed: [t.promised && t.owed > t.promised && `${fromPaise(t.owed - t.promised)} on cards`, t.promised && t.owed > t.promised && `${fromPaise(t.promised)} besides them`, t.billOnly && `of ${plural(t.billOnly, 'card', 'cards')} only the bill`, t.notKnown && `not known for ${plural(t.notKnown, 'card', 'cards')}`].filter(Boolean).join(' · ') || (cards.length ? 'the bills and what came after them' : 'the next payment of each, and all of a loan'),
    used: t.limit ? `${Math.round((t.used / t.limit) * 100)}% of ${fromPaise(t.limit)}` : now.some(c => c.limit != null) ? 'enter what you owe on each card' : 'enter the limits under Edit',
  };
  return [
    h('div', { class: 'tiles sums' },
      tile('Due now', fromPaise(t.due), notes.due, t.overdue ? 'up' : ''),
      cards.length > 0 && tile('Minimum on cards', t.cardBills && t.noMinimum === t.cardBills ? '—' : fromPaise(t.minimum), notes.minimum),
      tile('You owe in all', t.owed == null ? '—' : owed(t.owed), notes.owed),
      cards.length > 0 && tile('Limit used', t.used == null ? '—' : fromPaise(Math.max(0, t.used)), notes.used)),
    gapLine(t, () => enter({ gaps: true })),
    own.length > 0 && h('section', { class: 'card accounts' }, h('h3', {}, 'Credit cards'), own.map(line)),
    later.length > 0 && h('section', { class: 'card accounts' }, h('h3', {}, 'Pay later'), later.map(line)),
    GROUPS.map(kind => [kind, open.filter(s => s.commitment.kind === kind)]).filter(([, list]) => list.length).map(([kind, list]) => h('section', { class: 'card accounts' },
      h('h3', { class: 'both' }, KINDS[kind].group, (kind === 'lent' || kind === 'loan' || list.length > 1) && h('span', { class: 'muted' }, fromPaise(list.reduce((s, x) => s + x.counts, 0)))),
      list.map(s => commitmentLine(s, () => seeCommitment(s.commitment.id))))),
    strangers.length > 0 && h('section', { class: 'day coming' },
      h('div', { class: 'day-head' }, h('span', {}, 'Bills of cards that are not in the app')),
      strangers.map(b => dueRow(b, showCards)),
      strangers.map(({ reminder: r }) => h('button', { type: 'button', class: 'mini', onclick: () => edit({ type: 'credit_card', name: r.payee ?? '', bank: r.bank, last4: r.last4 }) }, `Add ${r.payee ?? 'this card'}${r.last4 ? ` ••${r.last4}` : ''}`))),
    h('button', { class: 'wide', onclick: add }, '+ Add what you owe'),
    byMonth(now),
    settled.length > 0 && h('details', { class: 'card accounts' }, h('summary', {}, `${settled.length} settled`), settled.map(s => commitmentLine(s, () => seeCommitment(s.commitment.id)))),
    h('p', { class: 'muted hint' }, 'The Android app can remind you before a bill is due, on the days and at the times that you choose.'),
  ];
}

const tile = (label, value, note, cls = '') => h('div', { class: 'tile' }, h('span', { class: 'tile-label' }, label), h('strong', { class: 'tile-value' }, value), h('span', { class: `tile-note ${cls}` }, note));

const nextBill = c => c.next ? `next bill on ${shortDate(c.next.made)}` : null;

function line(c) {
  const b = c.bill, open = b && isOpen(b);
  const words = !b ? (nextBill(c) ?? 'Enter the day its bill is made') : [billState(b), !open && nextBill(c)].filter(Boolean).join(' · ');
  return h('button', { type: 'button', class: 'account', onclick: () => enter({ card: c.card.id }) },
    h('span', { class: 'tx-main' },
      h('span', { class: 'tx-title' }, c.card.name),
      h('span', { class: `tx-sub ${open && b.overdue ? 'error' : ''}` }, words.replace(/^./, x => x.toUpperCase())),
      h('span', { class: 'tx-sub' }, c.owed == null ? (c.counts == null ? 'What you owe is not known yet' : 'Enter the day its bill is made to see all you owe') : c.owed < 0 ? owed(c.owed) : `You owe ${fromPaise(c.owed)}`),
      cardGap(c) && h('span', { class: 'tx-sub off' }, cardGap(c))),
    h('span', { class: `tx-amt ${open && b.left == null ? 'todo' : ''} ${open && b.overdue ? 'error' : ''}` }, !b ? '' : !open ? (b.total > 0 ? 'Paid' : '') : b.left == null && b.least == null ? 'Enter bill' : fromPaise(toPay(b))),
    limitBar(c));
}

// ---- Bills, month by month ----------------------------------------------------------

const short = p => (p < 0 ? '−' : '') + '₹' + new Intl.NumberFormat('en-IN', { notation: 'compact', maximumFractionDigits: 1 }).format(Math.abs(p) / 100);

// Columns, the oldest first: [{ day, paise, title, on, run }]. A sum is written on the last and the highest one, the others say theirs when you tap them.
function columns(items) {
  const most = Math.max(...items.map(i => i.paise)), top = items.findIndex(i => i.paise === most), last = items.length - 1, chosen = items.findIndex(i => i.on);
  const named = i => (chosen >= 0 ? i === chosen : i === last) || (i === top && Math.abs(top - (chosen >= 0 ? chosen : last)) > 1);
  return h('div', { class: `columns ${chosen >= 0 ? 'choose' : ''}` }, items.map((it, i) => h('button', { type: 'button', class: `column ${it.on ? 'on' : ''}`, title: it.title, 'aria-label': it.title, ...(it.on != null && { 'aria-pressed': String(it.on) }), onclick: it.run },
    h('span', { class: 'column-plot' }, named(i) && h('span', { class: 'column-sum' }, short(it.paise)), h('span', { class: 'column-fill', style: `height:${most > 0 ? Math.max(0, it.paise / most) * 100 : 0}%` })),
    h('span', { class: 'column-name' }, new Date(`${it.day}T00:00:00`).toLocaleDateString('en-IN', { month: 'short' })))));
}

// All cards together, and how much of a month each card was
function byMonth(cards) {
  const bills = cards.flatMap(c => c.bills.filter(b => b.made && b.total > 0).map(b => ({ b, c })));
  const months = [...new Set(bills.map(x => x.b.made.slice(0, 7)))].sort().slice(-COLUMNS);
  if (months.length < 2) return null;
  const of = m => bills.filter(x => x.b.made.startsWith(m)), sum = list => list.reduce((s, x) => s + x.b.total, 0);
  const month = months.includes(state.month) ? state.month : months.at(-1), shown = of(month).sort((x, y) => y.b.total - x.b.total), whole = sum(shown);
  return h('section', { class: 'card stat' },
    h('h3', {}, 'Bills by month'),
    columns(months.map(m => ({ day: `${m}-01`, paise: sum(of(m)), title: `${shortMonth(m)}: ${fromPaise(sum(of(m)))}`, on: m === month, run: () => { state.month = m; showCards(); } }))),
    h('p', { class: 'muted' }, `Bills made in ${shortMonth(month)}: ${fromPaise(whole)}`),
    shown.map(({ b, c }) => bar(c.card.name, b.total, whole, `${Math.round((b.total / whole) * 100)}% · ${billState(b, b !== c.bill)}`, () => seeBill(b))));
}

const bar = (label, part, whole, note, see) => h('button', { type: 'button', class: 'bar-row', onclick: see },
  h('span', { class: 'bar-label' }, h('span', {}, label), h('span', { class: 'bar-sum' }, fromPaise(part), h('span', { class: 'go', 'aria-hidden': 'true' }, ' ›'))),
  h('span', { class: 'bar' }, h('span', { class: 'bar-fill', style: `width:${whole ? (part / whole) * 100 : 0}%` })),
  h('span', { class: 'bar-note' }, note));

// ---- One card -------------------------------------------------------------------------

const period = (from, to) => ({ from, to, label: to === FAR ? `Since ${shortDate(from)}` : `${shortDate(from)} to ${shortDate(to)}` });

// What came and went on a card in some days: each sum opens its entries, unless it is not exactly those
function sums(c, flows, days, all, signs) {
  const own = c.entries.filter(t => t.occurred_on >= days.from && t.occurred_on <= days.to);
  return accountSums({ account: c.card, side: 'owe', month: flows }).filter(l => l.filter.kind !== 'net' && l.paise).map(l => {
    const some = own.filter(filterOf(l.filter, all)), exact = some.reduce((s, t) => s + paise(t.amount), 0) === l.paise;
    return sumLine({ label: l.label, value: (signs ? (l.came ? '−' : '+') : l.came ? '+' : '') + fromPaise(l.paise), note: exact ? entriesLabel(some.length) : null, cls: l.came ? 'came' : '', see: exact && (() => seeEntries(l.filter, { days })) });
  });
}

const emiLine = (p, signs) => p !== 0 && sumLine({ label: p > 0 ? 'Instalments of what is on EMI' : 'Turned into EMI', note: p > 0 ? null : 'less the instalments that came', value: (p < 0 ? (signs ? '−' : '+') : signs ? '+' : '') + fromPaise(Math.abs(p)), cls: p > 0 ? '' : 'came' });

function spentOn(c, days, title, { categories, methods }) {
  const now = c.entries.filter(t => t.occurred_on >= days.from && t.occurred_on <= days.to), s = statsOf({ now, before: [], categories, methods });
  if (!s.byCategory.length) return null;
  return h('section', { class: 'card stat' }, h('h3', {}, title),
    s.byCategory.map(l => bar(l.label, l.paise, s.spent.paise, `${entriesLabel(l.count)} · ${Math.round((l.paise / s.spent.paise) * 100)}%`, () => seeEntries({ ...l.filter, account: c.card.id }, { days }))));
}

function cardPage(c, all) {
  const { card, bill: b } = c, now = today();
  const missing = [!card.bill_day && 'the day its bill is made', !card.due_day && !card.due_after && 'when it is due', c.limit == null && 'its limit'].filter(Boolean);
  const known = c.known && (c.known.bill ? `From the bill of ${shortDate(c.known.day)}, and every entry after it.` : `From what you entered or its bank said on ${shortDate(c.known.day)}, and every entry after it.`);
  const told = c.bills.filter(x => x.total > 0), done = told.filter(x => x.state === 'paid'), columnsOf = [...told].reverse().filter(x => x.made).slice(-COLUMNS);
  return [
    title(card.name, 'Back to everything you owe', h('button', { onclick: () => edit(card) }, 'Edit')),
    h('section', { class: 'card' },
      c.owed == null ? h('button', { class: 'primary', onclick: () => edit(card) }, 'Enter what you owe')
        : h('p', { class: 'big' }, h('span', { class: 'tile-label' }, 'You owe'), h('strong', {}, owed(c.owed))),
      known && h('p', { class: 'muted' }, known),
      limitBar(c),
      c.emi > 0 && h('p', { class: 'muted' }, `Besides that, ${fromPaise(c.emi)} is still to come into its bills, for what you bought on EMI.`),
      c.shares.length > 0 && h('p', { class: 'muted' }, `One limit for this card and ${c.shares.map(m => m.name).join(', ')}.`),
      missing.length > 0 && h('p', { class: 'muted' }, `Add ${missing.join(', ').replace(/, ([^,]*)$/, ' and $1')} under Edit.`)),
    h('section', { class: 'card' },
      h('h3', {}, b ? 'This bill' : 'No bill yet'),
      b && billLines(b, c),
      b && h('button', { onclick: () => seeBill(b) }, 'See how it adds up'),
      h('div', { class: 'actions' },
        h('button', { onclick: () => step('Bill saved', askBill(c)) }, 'Enter bill'),
        h('button', { class: b && isOpen(b) ? 'primary' : '', onclick: () => step('Payment saved', askPayment(c)) }, 'Record payment'))),
    c.since && h('section', { class: 'card' },
      h('h3', {}, b?.made ? 'Since that bill' : `Since ${shortDate(c.since.from)}`),
      sums(c, c.since, period(c.since.from, FAR), all),
      emiLine(c.since.emi),
      c.since.earlier !== 0 && sumLine({ label: 'From the last days before that bill', note: 'it does not have them yet', value: (c.since.earlier < 0 ? '+' : '') + fromPaise(Math.abs(c.since.earlier)), cls: c.since.earlier < 0 ? 'came' : '' }),
      sinceJumps(c, c.since.from),
      c.entries.some(t => t.occurred_on >= c.since.from) ? null : h('p', { class: 'muted' }, 'No entries yet.'),
      c.next && h('p', { class: 'muted' }, `The next bill is made on ${shortDate(c.next.made)}${c.next.due ? ` and due on ${shortDate(c.next.due)}` : ''}.${c.owed > 0 ? ` So far it is ${fromPaise(c.owed)}${b && isOpen(b) && b.left > 0 ? ', with what is left of this one' : ''}.` : ''}`)),
    c.emis.some(e => !e.state.finished) && h('section', { class: 'card' },
      h('h3', {}, 'On EMI'),
      c.emis.filter(e => !e.state.finished).map(({ state: s }) => sumLine({ label: s.commitment.name, note: standing(s), value: fromPaise(s.left), see: () => seeCommitment(s.commitment.id) }))),
    told.length > 0 && h('section', { class: 'card stat' },
      h('h3', {}, 'Every bill'),
      columnsOf.length > 1 && columns(columnsOf.map(x => ({ day: x.made, paise: x.total, title: `Bill of ${shortDate(x.made)}: ${fromPaise(x.total)}`, run: () => seeBill(x) }))),
      h('p', { class: 'muted' }, `${plural(told.length, 'bill', 'bills')}, ${fromPaise(Math.round(told.reduce((s, x) => s + x.total, 0) / told.length))} on average. ${plural(done.filter(x => !x.late).length, 'was', 'were')} paid on time, ${done.filter(x => x.late).length} late.`),
      c.bills.map(x => sumLine({ label: x.made ? `Bill of ${shortDate(x.made)}` : `Due ${shortDate(x.due)}`, note: billState(x, x !== b), value: x.total == null ? '—' : fromPaise(x.total), cls: x.overdue && x === b ? 'late' : '', see: () => seeBill(x) }))),
    spentOn(c, period(addDays(now, -A_YEAR), FAR), 'What you spent on it in a year', all),
    h('button', { onclick: () => seeAccount(card.id) }, 'What came and went by month'),
  ];
}

export const title = (text, back, more) => h('div', { class: 'page-title' }, h('button', { 'aria-label': back, onclick: goBack }, '‹'), h('h2', {}, text), more);

function billLines(b, c) {
  const newest = b === c.bill, days = { from: b.made ? addDays(b.made, 1) : addDays(b.due, -60), to: newest ? FAR : c.bills[c.bills.indexOf(b) - 1].made ?? FAR };
  return [
    h('p', { class: newest && b.overdue ? 'error' : newest && b.interest ? 'running' : '' }, h('strong', {}, billState(b, !newest))),
    b.total == null && b.least == null && isOpen(b) && h('p', { class: 'muted' }, 'No message told of its amount, and what you owed then is not known. Enter the bill, and the app goes on from there.'),
    b.made && sumLine({ label: 'Made on', value: shortDate(b.made) }),
    b.total != null && sumLine({ label: 'Bill', note: b.estimated ? 'worked out from your entries' : null, value: fromPaise(b.total) }),
    b.least != null && sumLine({ label: 'Minimum', value: fromPaise(b.least) }),
    b.payments.map(t => sumLine({ label: `Paid on ${shortDate(t.occurred_on)}`, note: t.payment_method_id === c.card.id ? null : 'from your bank account', value: fromPaise(paise(t.amount)), cls: 'came',
      see: () => seeEntries(t.payment_method_id === c.card.id ? { kind: 'bill', direction: 'credit', account: c.card.id } : { kind: 'bill', direction: 'debit' }, { days: period(days.from, days.to) }) })),
    isOpen(b) && b.paid > 0 && b.left != null && sumLine({ label: 'Left', value: fromPaise(b.left), cls: 'total' }),
    isOpen(b) && !b.paid && b.left != null && b.total != null && b.left < b.total && sumLine({ label: 'Left', note: 'after the money that came back', value: fromPaise(b.left), cls: 'total' }),
    b.due && sumLine({ label: 'Due', value: shortDate(b.due) + (newest && isOpen(b) && b.due > today() ? ` · ${plural(daysBetween(today(), b.due), 'day', 'days')} left` : '') }),
  ];
}

// ---- One bill ---------------------------------------------------------------------------

function billPage(b, c, all) {
  const { check: k, reminder: r } = b, newest = b === c.bill;
  const days = k && period(k.from, b.made);
  const off = k?.difference;
  return [
    title(b.made ? `Bill of ${shortDate(b.made)}` : `Bill due ${shortDate(b.due)}`, `Back to ${c.card.name}`),
    h('section', { class: 'card' }, h('p', { class: 'muted' }, c.card.name), billLines(b, c),
      h('div', { class: 'actions' },
        h('button', { class: 'danger', onclick: () => step('Bill removed', removeBill(b).then(steps => { state.bill = null; return steps; })) }, 'Remove'),
        h('button', { onclick: () => step('Bill saved', askBill(c, b)) }, b.estimated ? 'Enter bill' : 'Change'),
        r.done_at && h('button', { onclick: () => step('Not paid yet', markPaid(b, false)) }, 'Not paid yet'),
        newest && isOpen(b) && h('button', { class: 'primary', onclick: () => step('Payment saved', askPayment(c)) }, 'Record payment'))),
    gapSection(b, c, all),
    b.made && h('section', { class: 'card' },
      h('h3', {}, 'How it adds up'),
      k ? [
        sumLine({ label: k.before.bill ? `Bill of ${shortDate(k.before.day)}` : `What you owed on ${shortDate(k.before.day)}`, note: k.before.estimated ? 'worked out from your entries' : null, value: fromPaise(k.before.paise),
          see: k.before.bill && (() => enter({ card: c.card.id, bill: k.before.bill })) }),
        sums(c, k.sums, days, all, true),
        emiLine(k.emi, true),
        k.bank !== 0 && sumLine({ label: 'Paid, but the card did not tell of it', note: 'your bank or you said so', value: '−' + fromPaise(k.bank), cls: 'came' }),
        k.earlier !== 0 && sumLine({ label: 'From the last days before', note: 'they were not in the bill before', value: (k.earlier < 0 ? '−' : '+') + fromPaise(Math.abs(k.earlier)), cls: k.earlier < 0 ? 'came' : '' }),
        k.later !== 0 && sumLine({ label: 'Of the last days, not in this bill', note: 'the next one has them', value: (k.later > 0 ? '−' : '+') + fromPaise(Math.abs(k.later)), cls: k.later > 0 ? 'came' : '' }),
        sumLine({ label: 'So it should be', value: fromPaise(k.expected), cls: 'total' }),
        off != null && [sumLine({ label: 'The bill', value: fromPaise(b.total) }),
          sumLine({ label: 'Difference', value: off ? (off > 0 ? '+' : '') + fromPaise(off) : fromPaise(0), cls: 'total' }),
          !b.gap && h('p', { class: 'muted' }, off ? 'Every entry is here. The rest is rounding.' : 'Every entry is here.')],
      ] : firstBill(b, c)),
    days && spentOn(c, days, 'What this bill is made of', all),
    r.raw_sms && h('section', { class: 'card' }, h('h3', {}, 'Original SMS'), h('p', { class: 'sms' }, r.raw_sms)),
  ];
}
