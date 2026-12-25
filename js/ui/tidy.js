// The shorter list of categories, merging two accounts, and reading saved entries again. What changes is in js/tidy.js.
import { liveRows, saveMany, undo, getMeta, setMeta } from '../db.js';
import { shorterList, mergedMethod, improvements, wrongRules } from '../tidy.js';
import { addTag } from '../history.js';
import { SHORT_LIST } from '../parser/resolve.js';
import { h, mount, money, shortDate, toast, formDialog } from './dom.js';

const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;
const gone = () => new Date().toISOString();
// Long enough to look at what it did before you take it back
const done = (text, steps, after) => toast(text, { stay: 20000, undo: async () => { await undo(steps); await after?.(); } });

// Everything that belongs to one category or payment method now belongs to another
function moved(column, rows, from, to, tag) {
  const of = table => rows[table].filter(r => r[column] === from);
  return [
    ...of('transactions').map(t => ({ table: 'transactions', row: { id: t.id, [column]: to, ...(tag && { tags: addTag(t.tags ?? [], tag) }) } })),
    ...['merchant_rules', 'commitments'].flatMap(table => of(table).map(r => ({ table, row: { id: r.id, [column]: to } }))),
  ];
}

async function read(...tables) {
  return Object.fromEntries(await Promise.all(tables.map(async t => [t, await liveRows(t)])));
}

// ---- Fewer categories ----------------------------------------------------------------

// A card that offers it, or null. always: also after "Keep mine"
export async function shorterListCard({ onDone, always = false }) {
  if (!always && await getMeta('shortList') === 'no') return null;
  const categories = await liveRows('categories'), plan = shorterList(categories);
  if (!plan) return null;
  const spending = categories.filter(c => c.kind === 'expense').length, fewer = plan.moves.filter(m => m.id !== m.to).length;
  // What is only renamed belongs in the picture too: "Bills with Bills & utilities, Rent"
  const old = id => categories.find(c => c.id === id).name;
  const name = id => plan.keep.find(k => k.id === id)?.name ?? old(id);
  const renamed = plan.keep.filter(k => k.name !== old(k.id) && !plan.moves.some(m => m.id === k.id)).map(k => ({ name: old(k.id), to: k.id }));
  const from = [...renamed, ...plan.moves];
  return h('section', { class: 'card offer' },
    h('h3', {}, 'A shorter list of categories'),
    h('p', {}, `${spending - fewer} for spending instead of ${spending}:`),
    h('ul', { class: 'plain' }, [...new Set(from.map(m => m.to))].sort((a, b) => SHORT_LIST.indexOf(name(a)) - SHORT_LIST.indexOf(name(b))).map(to => h('li', {}, h('strong', {}, name(to)), ` with ${from.filter(m => m.to === to).map(m => m.name).join(', ')}`))),
    h('p', { class: 'muted' }, 'Your entries move along and keep the old name as a tag, like #rent. Categories you made yourself stay.'),
    h('div', { class: 'actions' },
      !always && h('button', { onclick: async () => { await setMeta('shortList', 'no'); toast('You can still do it in Settings'); onDone(); } }, 'Keep mine'),
      h('button', { class: 'primary', onclick: async () => { await useShorterList(onDone); onDone(); } }, 'Use it')));
}

async function useShorterList(after) {
  const rows = await read('categories', 'transactions', 'merchant_rules', 'commitments');
  const plan = shorterList(rows.categories);
  if (!plan) return;
  const steps = await saveMany([
    ...plan.keep.map(row => ({ table: 'categories', row })),
    ...plan.moves.flatMap(m => moved('category_id', rows, m.id, m.to, m.tag)),
    ...plan.moves.filter(m => m.id !== m.to).map(m => ({ table: 'categories', row: { id: m.id, deleted_at: gone() } })),
  ]);
  done('You have the shorter list', steps, after);
}

// ---- Two accounts that are one -------------------------------------------------------

// Asks which one it goes into. Gives the id of that one, or null.
export async function mergeAccounts(from, others) {
  const v = await formDialog(`Merge ${from.name}`, [
    { name: 'into', label: 'Into', type: 'select', options: others.map(m => [m.id, m.name]) },
  ]);
  const into = v && others.find(m => m.id === v.into);
  if (!into) return null;
  const rows = await read('transactions', 'merchant_rules', 'payment_methods', 'commitments', 'reminders');
  const moves = moved('payment_method_id', rows, from.id, into.id);
  const steps = await saveMany([
    { table: 'payment_methods', row: { id: into.id, ...mergedMethod(from, into) } },
    ...moves,
    ...rows.reminders.filter(r => r.payment_method_id === from.id).map(r => ({ table: 'reminders', row: { id: r.id, payment_method_id: into.id } })),
    ...['pays_from', 'limit_from'].flatMap(k => rows.payment_methods.filter(m => m[k] === from.id && m.id !== into.id).map(m => ({ table: 'payment_methods', row: { id: m.id, [k]: into.id } }))),
    { table: 'payment_methods', row: { id: from.id, deleted_at: gone() } },
  ]);
  done(`${from.name} is part of ${into.name} now`, steps);
  return into.id;
}

// ---- Entries that can be read better now ---------------------------------------------

// They are read when you ask for it, because a year of SMS takes a moment
export const improveCard = ({ onDone }) => h('section', { class: 'card' },
  h('h3', {}, 'Improve saved entries'),
  h('p', { class: 'muted' }, 'The app reads bank SMS better than before. Entries that are here already can get a cleaner name, a better category and their payment number. You see every change first.'),
  h('button', { onclick: () => improve(onDone) }, 'See what would change'));

async function improve(after) {
  const rows = await read('transactions', 'merchant_rules', 'categories');
  const entries = improvements(rows.transactions, rows.merchant_rules, rows.categories);
  if (!entries.length) return toast('Everything is as good as the app can read it');
  const category = id => rows.categories.find(c => c.id === id)?.name ?? 'No category';
  const onlyNumber = x => Object.keys(x.patch).join() === 'ref_no';
  const shown = entries.filter(x => !onlyNumber(x)).sort((a, b) => b.entry.occurred_on.localeCompare(a.entry.occurred_on) || b.entry.created_at.localeCompare(a.entry.created_at));
  const numbers = entries.filter(onlyNumber);
  const change = (from, to) => h('span', { class: 'change' }, h('s', {}, from), ' → ', h('strong', {}, to));
  const line = (items, content) => { const box = h('input', { type: 'checkbox', checked: true, onchange: count }); return { items, box, el: h('label', { class: 'check improve' }, box, h('span', {}, content)) }; };
  const lines = [
    ...shown.map(x => line([x], [
      h('span', { class: 'muted' }, `${money(x.entry.amount)} · ${shortDate(x.entry.occurred_on)}`),
      'merchant' in x.patch && change(x.entry.merchant || 'No name', x.patch.merchant || 'No name'),
      'category_id' in x.patch && change(category(x.entry.category_id), category(x.patch.category_id)),
    ])),
    ...(numbers.length ? [line(numbers, `Add the payment number to ${plural(numbers.length, 'entry', 'entries')}`)] : []),
  ];
  const go = h('button', { class: 'primary', onclick: apply });
  const ticked = () => lines.filter(l => l.box.checked).flatMap(l => l.items);
  function count() { const n = ticked().length; go.textContent = n ? `Change ${plural(n, 'entry', 'entries')}` : 'Nothing ticked'; go.disabled = !n; }

  async function apply() {
    const some = ticked();
    const wrong = wrongRules(some, entries.filter(x => !some.includes(x)), rows.merchant_rules, rows.categories);
    dlg.close();
    const steps = await saveMany([
      ...some.map(x => ({ table: 'transactions', row: { id: x.entry.id, ...x.patch } })),
      ...wrong.map(r => ({ table: 'merchant_rules', row: { id: r.id, deleted_at: gone() } })),
    ]);
    done(`Changed ${plural(some.length, 'entry', 'entries')}`, steps, after);
    after();
  }

  const dlg = h('dialog', { class: 'sheet wide' },
    h('div', { class: 'sheet-head' }, h('h3', {}, 'Improve saved entries'), h('button', { type: 'button', onclick: () => dlg.close(), 'aria-label': 'Close' }, '✕')),
    h('p', { class: 'muted' }, 'Only what the app had filled in itself. Untick what should stay. The original messages are not changed.'),
    h('div', { class: 'opts' }, lines.map(l => l.el)),
    h('div', { class: 'actions' }, h('button', { onclick: () => dlg.close() }, 'Cancel'), go));
  dlg.addEventListener('close', () => dlg.remove());
  document.body.append(dlg);
  count();
  dlg.showModal();
}
