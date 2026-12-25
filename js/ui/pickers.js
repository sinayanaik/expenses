// Controls shared by the draft card and Settings: the category search sheet, the tag input
// and the payment-method form.
import { db, saveRow, saveStable, liveRows, live } from '../db.js';
import { owner } from '../supabase.js';
import { merchantKey } from '../parser/parse.js';
import { ruleKey, hasRole, CARD_BILL } from '../parser/resolve.js';
import { rankCategories, normTag, addTag, topTags } from '../history.js';
import { sideOf, canPayFrom, canBePaidFrom, entriesOf, balanceOf } from '../accounts.js';
import { limitOf } from '../cards.js';
import { cardData } from './reminders.js';
import { h, mount, formDialog } from './dom.js';

export const TYPES = [['credit_card', 'Credit card'], ['debit_card', 'Debit card'], ['bank_account', 'Bank account'],
                      ['upi', 'UPI'], ['wallet', 'Wallet'], ['cash', 'Cash']];
export const PAY_LATER = 'Pay later app';                          // to the rest of the app it is a credit card, with pay_later set
export const typeLabel = m => (m.pay_later ? PAY_LATER : TYPES.find(([t]) => t === m.type)?.[1]);

// ---- Category ----------------------------------------------------------------

// Opens the search sheet. Resolves to the chosen (or newly added) category row,
// null when closed without choosing, or { id: '' } for "No category".
export function pickCategory({ categories, catUse, current, kind = 'expense' }) {
  return new Promise(resolve => {
    let result = null;
    const search = h('input', { type: 'search', placeholder: 'Search or add a category', autocomplete: 'off',
                                enterkeyhint: 'go', 'aria-label': 'Search categories' });
    const list = h('div', { class: 'opts', role: 'listbox' });
    const done = value => { result = value; dlg.close(); };

    const add = async name => {
      name = name.trim().replace(/\s+/g, ' ');
      if (!name) return;
      done(await saveRow('categories', { name, kind, sort_order: categories.length }));
    };

    function paint() {
      const q = search.value;
      const { groups, exact } = rankCategories(categories, catUse, q);
      const opt = c => h('button', { type: 'button', class: `opt ${c.id === current ? 'on' : ''}`, role: 'option',
                                     'aria-selected': c.id === current, onclick: () => done(c) },
        h('span', {}, c.name), catUse.get(c.id) ? h('small', {}, `${catUse.get(c.id)}×`) : null);
      mount(list,
        !q.trim() && current && h('button', { type: 'button', class: 'opt none', onclick: () => done({ id: '' }) }, 'No category'),
        groups.map(g => [g.label && h('div', { class: 'opt-group' }, g.label), g.items.map(opt)]),
        q.trim() && !exact && h('button', { type: 'button', class: 'opt add', onclick: () => add(q) }, `+ Add “${q.trim().replace(/\s+/g, ' ')}”`));
    }

    search.addEventListener('input', paint);
    search.addEventListener('keydown', e => {
      if (e.key !== 'Enter') return;
      e.preventDefault();
      const { groups, exact } = rankCategories(categories, catUse, search.value);
      const hits = groups.flatMap(g => g.items);
      if (exact) done(exact);
      else if (hits.length === 1 && search.value.trim()) done(hits[0]);
      else if (search.value.trim()) add(search.value);
    });

    const dlg = h('dialog', { class: 'sheet' },
      h('div', { class: 'sheet-head' },
        h('h3', {}, 'Category'),
        h('button', { type: 'button', onclick: () => dlg.close(), 'aria-label': 'Close' }, '✕')),
      search, list);
    dlg.addEventListener('close', () => { dlg.remove(); resolve(result); });
    document.body.append(dlg);
    paint();
    dlg.showModal();
    search.focus();
  });
}

// A button that shows the chosen category and opens the sheet. `.value` is the category id.
// ctx() supplies { categories, catUse, kind } when the sheet opens.
export function categoryField({ ctx, onPick, onChange }) {
  const el = h('button', { type: 'button', class: 'picker', 'aria-haspopup': 'dialog' });
  const field = {
    el,
    value: '',
    paint() {
      const c = ctx().categories.find(x => x.id === field.value && !x.deleted_at);
      if (!c) field.value = '';
      el.textContent = c ? c.name : '— Category —';
      el.classList.toggle('empty', !c);
    },
    set(id) { field.value = id || ''; field.paint(); },
  };
  el.addEventListener('click', async () => {
    const c = await pickCategory({ ...ctx(), current: field.value });
    if (!c) return;
    await onPick?.(c);                        // e.g. reload the category list so a new one is known
    field.set(c.id);
    onChange?.(c);
  });
  return field;
}

// ---- Tags ----------------------------------------------------------------------

// Chips for the chosen tags, a text box (Enter or comma adds) with autocomplete from earlier tags,
// and a row of your most-used tags to tap. tagUse() returns the Map from buildHistory().
export function tagInput({ initial = [], tagUse, onChange }) {
  let tags = initial.map(normTag).filter(Boolean);
  const listId = `tags-${crypto.randomUUID().slice(0, 8)}`;
  const chips = h('div', { class: 'tag-chips' });
  const input = h('input', { type: 'text', list: listId, placeholder: 'Add a tag', enterkeyhint: 'done',
                             autocomplete: 'off', autocapitalize: 'none', 'aria-label': 'Add a tag' });
  const options = h('datalist', { id: listId });
  const suggest = h('div', { class: 'tag-suggest' });
  const el = h('div', { class: 'tags' }, chips, input, suggest, options);

  function paint() {
    const use = tagUse();
    mount(chips, tags.map(t => h('span', { class: 'tag' }, '#' + t,
      h('button', { type: 'button', 'aria-label': `Remove ${t}`, onclick: () => { tags = tags.filter(x => x !== t); paint(); onChange?.(); } }, '×'))));
    const top = topTags(use, 12).filter(t => !tags.some(x => x.toLowerCase() === t.toLowerCase())).slice(0, 6);
    mount(suggest, top.map(t => h('button', { type: 'button', class: 'chip', onclick: () => push(t) }, '#' + t)));
    mount(options, topTags(use, 50).map(t => h('option', { value: t })));
  }

  function push(text) {
    const next = addTag(tags, text);
    input.value = '';
    if (next !== tags) { tags = next; paint(); onChange?.(); }
  }

  input.addEventListener('keydown', e => {
    if (e.key === 'Enter' || e.key === ',') { e.preventDefault(); push(input.value); }
    else if (e.key === 'Backspace' && !input.value && tags.length) { tags = tags.slice(0, -1); paint(); onChange?.(); }
  });
  input.addEventListener('input', e => {
    if (input.value.includes(',')) push(input.value);
    else if (e.inputType === 'insertReplacementText' || (!e.inputType && input.value)) push(input.value);   // picked from the autocomplete list
  });
  input.addEventListener('blur', () => push(input.value));

  paint();
  return {
    el,
    get() { return addTag(tags, input.value); },          // includes a tag typed but not yet confirmed
    set(list) { tags = list.map(normTag).filter(Boolean); input.value = ''; paint(); },
    paint,
  };
}

// ---- Payment method form ---------------------------------------------------------

// "20,000.50" -> 20000.5, or null when it is empty
const number = text => text ? Number(text.replace(/[,₹\s−]/g, c => c === '−' ? '-' : '')) : null;
const AMOUNT = '[\\-−]?₹?[\\d,]+(\\.\\d{1,2})?';

// Add (no argument) or edit a payment method. Resolves to the saved row, or null when cancelled.
export async function editMethod(m = {}) {
  const { methods, rows, cards } = await cardData();
  const accounts = methods.filter(a => a.id !== m.id && !a.archived && canBePaidFrom(a));
  const others = methods.filter(a => a.id !== m.id && !a.archived && a.type === 'credit_card' && limitOf(a, methods).id !== m.id);
  // Shows what it has now, not what it had when you entered it. On a card its bills count too
  const card = cards.find(c => c.card.id === m.id), has = card ? card.owed : m.id ? balanceOf(m, entriesOf(m, methods, rows)) : null;
  const balance = has == null ? '' : (has / 100).toFixed(2).replace(/\.00$/, '');
  const typed = v => (v.type === 'pay_later' ? { type: 'credit_card', pay_later: true } : { type: v.type, pay_later: null }), isLater = v => v.type === 'pay_later';
  const isCard = v => typed(v).type === 'credit_card', side = v => sideOf(typed(v)), day = i => [String(i + 1), String(i + 1)];
  const v = await formDialog(m.id ? 'Edit payment method' : 'New payment method', [
    { name: 'name', label: 'Name', required: true, placeholder: m.pay_later ? 'LazyPay' : 'SBI Credit Card' },
    { name: 'type', label: 'Type', type: 'select', options: [TYPES[0], ['pay_later', PAY_LATER], ...TYPES.slice(1)] },
    { name: 'bank', label: 'Bank (as the parser names it)', placeholder: 'SBI, HDFC, ICICI, Axis…', show: v => !isLater(v) },
    { name: 'last4', label: 'Last 4 digits', inputmode: 'numeric', maxlength: 4, pattern: '\\d{4}', show: v => !isLater(v) },
    { name: 'balance', label: v => isCard(v) ? 'What you owe on it now (₹)' : 'What is in it now (₹)', inputmode: 'decimal', pattern: AMOUNT, placeholder: 'Optional',
      note: 'Enter it once. The app then keeps count with every entry, and you can correct it here at any time.', show: side },
    { name: 'credit_limit', label: 'Credit limit (₹)', inputmode: 'decimal', pattern: '₹?[\\d,]+(\\.\\d{1,2})?', placeholder: 'Optional', show: v => isCard(v) && !v.limit_from },
    others.length > 0 && { name: 'limit_from', label: 'Its limit', type: 'select', options: [['', 'Its own'], ...others.map(a => [a.id, `Shared with ${a.name}`])], note: 'Some banks give one limit for all your cards.', show: isCard },
    { name: 'bill_day', label: 'Day the bill is made', type: 'select', options: [['', 'Not set'], ...Array.from({ length: 31 }, (_, i) => day(i))], note: 'It is on every bill. In a shorter month it is the last day.', show: isCard },
    { name: 'due', label: 'The bill is due', type: 'select', options: [['', 'Not set'], ['day', 'On the same day each month'], ['after', 'So many days after it is made']], show: isCard },
    { name: 'due_day', label: 'Day it is due', type: 'select', options: Array.from({ length: 31 }, (_, i) => day(i)), show: v => isCard(v) && v.due === 'day' },
    { name: 'due_after', label: 'Days after it is made', inputmode: 'numeric', pattern: '[1-9]|[1-5]\\d|60', required: true, placeholder: '18', show: v => isCard(v) && v.due === 'after' },
    { name: 'pays_from', label: 'Takes money from', type: 'select', options: [['', 'Not set'], ...accounts.map(a => [a.id, a.name])],
      note: 'What you pay with it then comes off that account.', show: canPayFrom },
    { name: 'keywords', label: v => isLater(v) ? 'How its SMS calls it (comma separated)' : 'Extra keywords in its SMS (comma separated)', placeholder: m.pay_later ? 'Its name, when you leave this empty' : 'sbicard' },
    { name: 'is_default', label: 'Default for manual entries', type: 'checkbox' },
    { name: 'archived', label: 'Archived (hidden from pickers)', type: 'checkbox' },
  ].filter(Boolean), { ...m, type: m.pay_later ? 'pay_later' : m.type ?? 'credit_card', balance, due: m.due_after ? 'after' : m.due_day ? 'day' : '', keywords: (m.keywords || []).join(', ') });
  if (!v) return null;
  const { due, ...entered } = v;
  const details = {
    // Untouched, it goes on from what you entered before. Changed, it is what the account has from now on.
    ...(!side(v) || !v.balance ? { balance: null, balance_at: null }
      : v.balance === balance && side(v) === sideOf(m) ? { balance: m.balance, balance_at: m.balance_at }
      : { balance: number(v.balance), balance_at: new Date().toISOString() }),
    credit_limit: isCard(v) ? number(v.credit_limit) : null,
    bill_day: isCard(v) && v.bill_day ? Number(v.bill_day) : null,
    due_day: isCard(v) && due === 'day' ? Number(v.due_day) : null, due_after: isCard(v) && due === 'after' ? Number(v.due_after) : null,
    limit_from: isCard(v) && v.limit_from ? v.limit_from : null,
    pays_from: canPayFrom(v) && v.pays_from ? v.pays_from : null,
  };
  const words = v.keywords.split(',').map(k => k.trim()).filter(Boolean);
  const row = await saveRow('payment_methods', { ...m, ...entered, ...typed(v), ...details, bank: isLater(v) ? null : v.bank || null, last4: isLater(v) ? null : v.last4 || null,
    keywords: isLater(v) && !words.length ? [v.name] : words });
  if (isLater(v) && !(m.id && m.pay_later)) await billOf(row.name);
  if (row.is_default) {                       // only one default
    for (const o of await liveRows('payment_methods'))
      if (o.id !== row.id && o.is_default) await saveRow('payment_methods', { id: o.id, is_default: false });
  }
  return row;
}

// Money that goes to a pay later app pays its bill, and is not spent again. Unless you have said something about it
async function billOf(name) {
  const key = ruleKey(merchantKey(name), 'debit'), category = (await liveRows('categories')).find(c => hasRole(c, CARD_BILL));
  if (!merchantKey(name) || !category || live(await db.merchant_rules.where('merchant_key').equals(key).toArray()).length) return;
  await saveStable('merchant_rules', await owner(), `:rule:${key}`, { merchant_key: key, category_id: category.id, payment_method_id: null, hits: 1, deleted_at: null });
}
