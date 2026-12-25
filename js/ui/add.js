// Add screen: paste one or many SMS -> one draft card each -> check -> save. Several at once show as one line each.
// The same card, filled from a saved row, is the editor the List screen opens.
import { db, saveRow, saveMany, saveStable, stableId, softDelete, undo, liveRows, live, getMeta } from '../db.js';
import { owner } from '../supabase.js';
import { parseSms, splitMessages, merchantKey } from '../parser/parse.js';
import { matchPaymentMethod, suggestCategory, ruleFor, ruleKey, fingerprint, hasRole, tellsOfCardBill, CARD_BILL, CASHBACK, REFUNDS, LENDING } from '../parser/resolve.js';
import { paise } from '../accounts.js';
import { h, $, mount, money, today, shortDate, toast } from './dom.js';
import { installCard } from './install.js';
import { buildHistory, lastTimeSuggestion, purchaseOf } from '../history.js';
import { pickCategory, categoryField, tagInput, editMethod } from './pickers.js';
import { swipeable } from './swipe.js';
import { shorterListCard } from './tidy.js';
import { readReminder, draftReminder, daysBetween } from '../reminders.js';
import { isPersonal, isRegular } from '../commitments.js';
import { addToCredit, lendingCategory } from './commitments.js';
import { dueList, dueSection, keepReminder, askReminder, isKept, reminderText } from './reminders.js';

let drafts = [];                             // cards waiting on the Add screen
let ctx = { methods: [], categories: [], rules: [], commitments: [], history: buildHistory([]) };
const OTHER = '__other__';                 // the "Other… (type a name)" payment method option
const NEW = '__new__';                     // the card or account that the SMS names and that is not in the list yet

async function loadContext() {
  const [methods, categories, rules, commitments, txs] = await Promise.all(
    ['payment_methods', 'categories', 'merchant_rules', 'commitments', 'transactions'].map(liveRows));
  ctx = {
    history: buildHistory(txs),
    methods: methods.filter(m => !m.archived),
    categories: categories.sort((a, b) => a.sort_order - b.sort_order || a.name.localeCompare(b.name)),
    rules,
    commitments: commitments.sort((a, b) => a.name.localeCompare(b.name)),
  };
  return ctx;
}

export async function showAdd() {
  const root = $('#view-add');
  if (!root.dataset.ready) { build(root); root.dataset.ready = '1'; }
  await loadContext();
  drafts.forEach(d => d.refresh());          // methods or categories may have changed elsewhere
  mount($('#offer'), await shorterListCard({ onDone: showAdd }));
  await showDue();
}

// The next bills, below what you just pasted
async function showDue() {
  mount($('#due'), dueSection(await dueList(), showDue, { max: 3, onAll: () => dispatchEvent(new CustomEvent('go', { detail: 'cards' })) }));
}

function build(root) {
  const box = h('textarea', { id: 'sms-box', rows: 4, placeholder: 'Paste SMS here — one or many',
                              'aria-label': 'Paste SMS here' });
  const readBox = () => { const t = box.value; box.value = ''; parseIntoDrafts(t); };
  box.addEventListener('paste', () => setTimeout(readBox, 0));   // pasting is enough, no extra tap
  root.append(
    h('section', { class: 'paste' },
      box,
      h('div', { class: 'row gap' },
        navigator.clipboard?.readText && h('button', { class: 'primary', onclick: fromClipboard }, 'Paste from clipboard'),
        h('button', { onclick: readBox }, 'Read text'),
        h('button', { onclick: addManual }, '+ Add manually'))),
    installCard({ compact: true }),
    h('div', { id: 'offer' }),
    h('p', { id: 'swipe-hint', class: 'muted', hidden: true }, 'Swipe right to save, left to skip. Tap a payment to change it.'),
    h('div', { id: 'drafts' }),
    h('div', { id: 'save-all', class: 'save-all', hidden: true },
      h('button', { class: 'primary wide', onclick: saveAll }, 'Save all')),
    h('div', { id: 'due' }));
}

async function fromClipboard() {
  try { await parseIntoDrafts(await navigator.clipboard.readText()); }
  catch { toast('Clipboard access was blocked: long-press the box and paste instead'); }
}

// Text from the box, the clipboard, Ctrl+V or the Android share sheet
export async function parseIntoDrafts(text) {
  text = (text || '').trim();
  if (!text) return;
  const msgs = splitMessages(text);
  if (!msgs.length) msgs.push(text);
  await loadContext();
  const first = drafts.length;
  for (const raw of msgs) {
    const r = readReminder(raw, today());
    addCard(r ? { kind: 'reminder', r, kept: await isKept(r) } : await fromSms(raw), { short: msgs.length > 1 });
  }
  drafts[first]?.el.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
}

async function fromSms(raw, force = false) {
  const p = parseSms(raw);
  if (p.warnings.length && !force) return { kind: 'notice', p };
  const pm = matchPaymentMethod(p, ctx.methods);
  const sug = suggestCategory(p, ctx.rules, ctx.categories, purchaseOf(p, ctx.history)?.category_id);
  const rule = ruleFor(p, ctx.rules, ctx.categories);
  // No card or account in the SMS (e.g. a bare UPI alert): use the method you picked for this merchant last time
  const methodId = pm.isNew ? (!pm.method && rule?.payment_method_id) || null : pm.method.id;
  const fp = fingerprint(p);
  return {
    kind: 'draft',
    tx: { amount: p.amount, direction: p.direction, occurred_on: p.date, merchant: p.merchant,
          payment_method_id: methodId, category_id: sug.category?.id ?? null, notes: null, tags: [],
          source: 'sms', raw_sms: p.raw, ref_no: p.ref, fingerprint: fp },
    auto: { amount: p.amount != null, direction: true, occurred_on: true, merchant: !!p.merchant,
            payment_method_id: !!methodId, category_id: sug.source === 'learned' ? 'learned' : !!sug.category },
    suggestedCategoryId: sug.category?.id ?? null,
    newMethod: pm.isNew ? pm.method : null,
    dup: await findDuplicate(fp, p),
  };
}

// A refund can say the same as its payment, but for the direction. So that counts too: what the SMS said, not what you made of it.
async function findDuplicate(fp, p) {
  const { direction } = p;
  const saved = live(await db.transactions.where('fingerprint').startsWith(fp).toArray())         // with "#…" when it was saved next to another
    .find(t => t.fingerprint.split('#')[0] === fp && (t.raw_sms ? parseSms(t.raw_sms).direction : t.direction) === direction);
  if (saved) return { tx: saved, where: 'already saved' };
  const queued = drafts.find(d => d.d.tx?.fingerprint === fp && parseSms(d.d.tx.raw_sms).direction === direction);
  if (queued) return { tx: queued.d.tx, where: 'also in this paste' };
  // You said that a card bill or the rent is paid, and days later its SMS comes
  const bills = new Set(tellsOfCardBill(p) ? ctx.categories.filter(c => hasRole(c, CARD_BILL)).map(c => c.id) : []);
  const typed = (await liveRows('transactions')).find(t => t.source === 'manual' && t.direction === direction && (t.commitment_id || bills.has(t.category_id)) && paise(t.amount) === paise(p.amount) && Math.abs(daysBetween(t.occurred_on, p.date ?? today())) <= PAID_BEFORE);
  return typed ? { tx: typed, where: 'which you entered' } : null;
}
const PAID_BEFORE = 5;                       // days

function addManual() {
  loadContext().then(() => {
    const def = ctx.methods.find(m => m.is_default);
    addCard({
      kind: 'draft', auto: {}, suggestedCategoryId: null,
      tx: { amount: null, direction: 'debit', occurred_on: today(), merchant: null, payment_method_id: def?.id ?? null,
            category_id: null, notes: null, tags: [], source: 'manual', fingerprint: null },
    }, { top: true });
  });
}

// short: one line instead of the whole card
function addCard(d, { top = false, short = false } = {}) {
  const card = d.kind === 'notice' ? noticeCard(d) : d.kind === 'reminder' ? reminderCard(d) : draftCard(d, { onDone: saved => dismiss(card, saved) });
  if (short && d.kind === 'draft') shorten(card);
  putBack(card, top ? 0 : drafts.length);
  if (top) card.el.querySelector('input')?.focus();
  return card;
}

function putBack(card, at) {
  $('#drafts').insertBefore(card.el, drafts[at]?.el ?? null);
  drafts.splice(at, 0, card);
  updateSaveAll();
}

function removeCard(card) {
  card.el.remove();
  drafts = drafts.filter(c => c !== card);
  updateSaveAll();
}

const savedAs = row => `Saved ${money(row.amount)}${row.merchant ? ' · ' + row.merchant : ''}`;

// A card is done: saved ({ row, steps } from commit()) or skipped (null). Undo puts it back where it was.
function dismiss(card, saved) {
  const at = drafts.indexOf(card);
  removeCard(card);
  if (saved) learned();
  toast(saved ? savedAs(saved.row) : 'Skipped', { undo: async () => {
    if (saved) await undo(saved.steps);
    await restore(card, at);
  } });
}

async function restore(card, at) {
  card.reset?.();
  putBack(card, Math.min(at, drafts.length));
  await learned();
}

// What was just saved, or taken back, can say more about the others: payments to the same shop get its category
async function learned() {
  await loadContext();
  drafts.forEach(c => { c.suggestAgain?.(); c.refresh(); });
  await showDue();                           // a payment ticks off its bill
}

const canSave = c => c.d.kind === 'reminder' || (c.d.kind === 'draft' && !c.d.dup);

function updateSaveAll() {
  const n = drafts.filter(canSave).length;
  const bar = $('#save-all');
  bar.hidden = n < 2;
  bar.querySelector('button').textContent = `Save all (${n})`;
  $('#swipe-hint').hidden = !drafts.some(c => c.isShort?.());
}

async function saveAll() {
  const done = [];
  for (const card of [...drafts]) {
    if (!canSave(card)) continue;
    const saved = await card.commit(true);
    if (!saved) continue;
    done.push({ card, at: drafts.indexOf(card), steps: saved.steps });
    removeCard(card);
  }
  if (!done.length) return;
  await showDue();
  const bills = done.filter(x => x.card.d.kind === 'reminder').length, entries = done.length - bills;
  const words = [entries && `${entries} ${entries === 1 ? 'entry' : 'entries'}`, bills && `${bills} ${bills === 1 ? 'reminder' : 'reminders'}`].filter(Boolean).join(' and ');
  toast(`Saved ${words}`, { undo: async () => {
    for (const { card, at, steps } of done.reverse()) { await undo(steps); await restore(card, at); }
  } });
}

// Turns a card into one line, so that many payments fit on the screen. Push it right to save, left to skip, tap it for the card.
function shorten(card) {
  const text = h('button', { type: 'button', class: 'line-main', onclick: () => expand() });
  const quick = (label, sign, run) => h('button', { type: 'button', class: 'quick', 'aria-label': label, title: label, onclick: run }, sign);
  const line = h('div', { class: 'line' }, text, quick('Skip', '✕', () => skip()), quick('Save', '✓', () => save()));
  const swipe = swipeable(line, { right: { label: 'Save', className: 'good', run: () => save() }, left: { label: 'Skip', run: () => skip() } });
  const whole = card.el, refresh = card.refresh;
  whole.hidden = true;
  card.el = h('div', { class: 'line-item' }, swipe, whole);

  function paint() {
    const b = card.brief();
    swipe.querySelector('.to-right').textContent = card.d.dup || !b.amount ? 'Check' : b.category ? 'Save' : 'Choose category';
    mount(text,
      h('span', { class: 'tx-main' },
        h('span', { class: 'tx-title' }, b.merchant || (b.direction === 'credit' ? 'Money in' : 'Payment')),
        h('span', { class: 'tx-sub' }, [b.category, b.method || 'Unknown card or account', shortDate(b.date)].filter(Boolean).join(' · ')),
        card.d.dup ? h('span', { class: 'tx-sub error' }, 'Possible duplicate') : !b.category && h('span', { class: 'tx-sub todo' }, 'Choose a category')),
      h('span', { class: `tx-amt ${b.direction}` }, b.amount ? (b.direction === 'credit' ? '+' : '') + money(b.amount) : 'No amount'));
  }
  function expand() {
    swipe.hidden = true;
    whole.hidden = false;
    updateSaveAll();
    return false;                            // for swipeable(): the line does not go away
  }
  async function save() {
    // Something to look at first, so not in one move
    if (card.d.dup || !card.brief().amount) return expand();
    if (!card.brief().category && !await card.chooseCategory()) return false;
    const saved = await card.commit();
    return saved ? dismiss(card, saved) : false;
  }
  const skip = () => dismiss(card, null);

  card.isShort = () => !swipe.hidden;
  card.reset = () => swipe.reset();
  card.refresh = () => { refresh(); paint(); };
  paint();
}

// You say what it is after all: the card becomes that of a payment
async function asPayment(card, raw) {
  const next = draftCard(await fromSms(raw, true), { onDone: saved => dismiss(next, saved) });
  drafts[drafts.indexOf(card)] = next;
  card.el.replaceWith(next.el);
  updateSaveAll();
}

// A bill that is still to be paid, or autopay that is coming
function reminderCard(d) {
  const { title, note } = reminderText(d.r);
  const self = { d, refresh() {}, commit: async () => ({ steps: await keepReminder(d.r) }) };
  self.el = h('div', { class: 'card notice reminder' },
    h('strong', {}, title),
    h('p', { class: 'muted' }, `${note}. ${d.kept ? 'Already under Coming up.' : 'Not counted as spent.'}`),
    h('p', { class: 'sms' }, d.r.raw_sms),
    h('div', { class: 'actions' },
      h('button', { onclick: () => removeCard(self) }, 'Ignore'),
      h('button', { onclick: () => asPayment(self, d.r.raw_sms) }, 'It is a payment'),
      h('button', { class: 'primary', onclick: () => keep(self, d.r) }, 'Keep')));
  return self;
}

async function keep(card, r) {
  const steps = await keepReminder(r), at = drafts.indexOf(card);
  removeCard(card);
  await showDue();
  toast(`Under Coming up: ${reminderText(r).title}`, { undo: async () => { await undo(steps); await restore(card, at); } });
}

// SMS that is not a transaction (OTP, request, statement)
function noticeCard(d) {
  const self = { d, refresh() {} };
  self.el = h('div', { class: 'card notice' },
    h('strong', {}, 'Not a transaction'),
    h('p', { class: 'muted' }, d.p.warnings.join(' · ')),
    h('p', { class: 'sms' }, d.p.raw),
    h('div', { class: 'actions' },
      h('button', { onclick: () => removeCard(self) }, 'Ignore'),
      h('button', { onclick: async () => { const r = await askReminder(draftReminder(d.p.raw, today())); if (r) keep(self, r); } }, 'A bill to pay later'),
      h('button', { onclick: () => asPayment(self, d.p.raw) }, 'Add anyway')));
  return self;
}

// The draft card. d = { tx, auto, suggestedCategoryId, newMethod?, dup? }
// onDone gets what commit() gave, or null when you skip or cancel.
function draftCard(d, { editing = false, onDone }) {
  const tx = d.tx;
  let dir = tx.direction || 'debit';
  let categoryTouched = false, methodTouched = false, busy = false;
  let suggestion = null;                     // what the "Last time" strip would apply
  let stripKey = '';                         // what the strip currently shows, so it is only redrawn when that changes

  const badge = field => d.auto[field] ? h('em', { class: `badge ${d.auto[field] === 'learned' ? 'learned' : ''}` },
                                           d.auto[field] === 'learned' ? 'learned' : 'auto') : null;
  // The "auto" badge goes as soon as you change the field yourself
  const dropBadge = e => (e.target || e).closest('label, .field, .amount-row')?.querySelector('.badge')?.remove();
  const stamp = fieldEl => {                 // marks a field filled by "Last time"
    const title = fieldEl.querySelector(':scope > span');
    title.querySelector('.badge')?.remove();
    title.append(' ', h('em', { class: 'badge learned' }, 'last time'));
  };

  const amount = h('input', { type: 'text', inputmode: 'decimal', class: 'amount', placeholder: '0.00', 'aria-label': 'Amount',
                              value: tx.amount != null ? tx.amount.toFixed(2) : '', oninput: e => { dropBadge(e); mark(); } });
  const segs = ['debit', 'credit'].map(v => h('button', { type: 'button', class: 'seg', dataset: { v },
    onclick: e => { dir = v; dropBadge(e); paintDir(); updateSuggestion(); } }, v === 'debit' ? 'Debit' : 'Credit'));
  const date = h('input', { type: 'date', value: tx.occurred_on || today(), onchange: dropBadge });
  const merchant = h('input', { type: 'text', value: tx.merchant || '', placeholder: 'Merchant or person',
                                oninput: e => { dropBadge(e); mark(); updateSuggestion(); },
                                onchange: () => { resuggest(); updateSuggestion(); } });

  // Payment method: pick, add, edit, or type a name that is not in the list
  const method = h('select', { 'aria-label': 'Payment method', onchange: onMethod });
  const methodName = h('input', { type: 'text', hidden: true, placeholder: 'Type a name, e.g. Cash or Wife’s card',
                                  'aria-label': 'New payment method name', oninput: mark });
  const newBtn = h('button', { type: 'button', class: 'mini', onclick: newMethod }, '+ New');
  const editBtn = h('button', { type: 'button', class: 'mini', onclick: editSelected }, 'Edit');
  // The last four digits make a new card certain enough to choose it. A bank name alone is only offered.
  const sure = /^\d{4}$/.test(d.newMethod?.last4 ?? '');
  let chip = d.newMethod && !sure && !tx.payment_method_id
    ? h('button', { type: 'button', class: 'chip new', onclick: saveNewMethod }, `New: ${d.newMethod.name} · Save`)
    : null;

  const category = categoryField({
    ctx: () => ({ categories: ctx.categories, catUse: ctx.history.catUse, kind: dir === 'credit' ? 'income' : 'expense' }),
    onPick: async () => { await loadContext(); drafts.forEach(c => c !== self && c.refresh()); },   // a new category is known everywhere
    onChange: () => { categoryTouched = true; dropBadge(category.el); mark(); updateSuggestion(); },
  });
  category.value = tx.category_id || '';

  const notes = h('input', { type: 'text', value: tx.notes || '', placeholder: 'Optional' });
  // The rent, loan or person that this is for. Only there once you have one
  const partOf = h('select', { onchange: onPartOf });
  const partField = h('label', { class: 'wide' }, h('span', {}, 'Part of'), partOf);
  const tags = tagInput({ initial: tx.tags || [], tagUse: () => ctx.history.tagUse, onChange: updateSuggestion });

  const methodField = h('div', { class: 'field wide' },
    h('span', {}, 'Payment method ', badge('payment_method_id')),
    h('div', { class: 'row gap' }, method, newBtn, editBtn), methodName, chip);
  const categoryFieldEl = h('div', { class: 'field' }, h('span', {}, 'Category ', badge('category_id')), category.el);
  const tagsFieldEl = h('div', { class: 'field wide' }, h('span', {}, 'Tags'), tags.el);
  const suggest = h('div', { class: 'last-time wide', hidden: true });

  const saveBtn = h('button', { class: 'primary', onclick: async () => { const saved = await commit(); if (saved) onDone(saved); } }, d.dup ? 'Save anyway' : 'Save');
  const el = h('div', { class: 'card draft' },
    d.dup && h('div', { class: 'banner warn' },
      h('strong', {}, 'Possible duplicate'), ` — ${money(d.dup.tx.amount)} · ${d.dup.tx.merchant || 'no merchant'} · ${d.dup.tx.occurred_on}, ${d.dup.where}.`),
    h('div', { class: 'amount-row' }, amount, h('div', { class: 'segs' }, segs), badge('amount')),
    h('div', { class: 'grid' },
      h('label', {}, h('span', {}, 'Date ', badge('occurred_on')), date),
      h('label', {}, h('span', {}, 'Merchant ', badge('merchant')), merchant),
      suggest,
      methodField,
      categoryFieldEl,
      h('label', {}, h('span', {}, 'Notes'), notes),
      partField,
      tagsFieldEl),
    tx.raw_sms && h('details', { class: 'sms' }, h('summary', {}, 'Original SMS'), h('p', {}, tx.raw_sms)),
    h('div', { class: 'actions' },
      editing && h('button', { class: 'danger', onclick: remove }, 'Delete'),
      editing && !tx.commitment_id && h('button', { onclick: async () => { onDone(null); await toCredit(tx); } }, 'Add to Credit…'),
      h('button', { onclick: () => onDone(null) }, editing ? 'Cancel' : 'Skip'),
      saveBtn));

  const self = { el, d, refresh, commit, brief, chooseCategory, suggestAgain };

  function paintDir() {
    segs.forEach(b => b.classList.toggle('on', b.dataset.v === dir));
    el.classList.toggle('credit', dir === 'credit');
  }

  function fill(select, items, current, blank) {
    select.replaceChildren(h('option', { value: '' }, blank),
      ...items.map(r => h('option', { value: r.id, selected: r.id === current }, r.name)));
    select.value = current && items.some(r => r.id === current) ? current : '';
  }

  const selectedMethodId = () => method.value && method.value !== OTHER && method.value !== NEW ? method.value : null;
  const syncMethodButtons = () => { editBtn.disabled = !selectedMethodId(); };

  function refresh() {
    let m = method.value || tx.payment_method_id;
    // A method saved from another card (or device) may be the one this SMS was asking for
    const wanted = d.newMethod && (m === NEW || (!m && !methodTouched));
    const hit = wanted && ctx.methods.find(x => x.last4 && x.last4 === d.newMethod.last4 && x.bank === d.newMethod.bank);
    if (hit) { m = hit.id; chip?.remove(); chip = null; }
    else if (wanted && sure) m = NEW;
    const other = method.value === OTHER;
    fill(method, ctx.methods, other ? '' : m, '— Payment method —');
    if (sure && !hit) method.append(h('option', { value: NEW }, `${d.newMethod.name} (new)`));
    method.append(h('option', { value: OTHER }, 'Other… (type a name)'));
    if (other || m === NEW) method.value = other ? OTHER : NEW;
    category.paint();
    fillPartOf();
    syncMethodButtons();
    mark();
    updateSuggestion();
  }

  function fillPartOf() {
    const chosen = partOf.options.length ? partOf.value : tx.commitment_id;
    const some = ctx.commitments.filter(c => c.id === chosen || c.id === tx.commitment_id || (!c.done_at && c.kind !== 'card_emi'));
    fill(partOf, some, chosen, 'Nothing');
    partField.hidden = !some.length;
  }

  // Money between friends is neither spent nor received, so it has a category of its own
  async function onPartOf() {
    const c = ctx.commitments.find(c => c.id === partOf.value);
    if (!c || !isPersonal(c)) return;
    const { id } = await lendingCategory();
    await loadContext();
    category.set(id);
    categoryTouched = true;
    mark();
    updateSuggestion();
  }

  // Missing fields are highlighted, never blocking except the amount
  function mark() {
    amount.classList.toggle('missing', !(Number(amount.value.replace(/[,₹\s]/g, '')) > 0));
    merchant.classList.toggle('missing', !merchant.value.trim());
    method.classList.toggle('missing', !method.value || (method.value === OTHER && !methodName.value.trim()));
    category.el.classList.toggle('missing', !category.value);
  }

  function onMethod(e) {
    dropBadge(e);
    methodTouched = true;
    chip?.remove(); chip = null;
    methodName.hidden = method.value !== OTHER;
    if (method.value === OTHER) methodName.focus();
    syncMethodButtons();
    mark();
    updateSuggestion();
  }

  // Typed or corrected merchant: suggest its category, unless you already picked one
  function resuggest() {
    if (categoryTouched) return;
    const id = guess();
    if (!id) return;
    category.set(id);
    d.suggestedCategoryId = id;
    mark();
  }

  // The same for a card that waits, when something was learned or forgotten since
  function suggestAgain() {
    if (categoryTouched || editing) return;
    d.suggestedCategoryId = guess() ?? tx.category_id ?? null;
    category.set(d.suggestedCategoryId);
  }

  function guess() {
    const name = merchant.value.trim();
    const { instrumentType = null, viaUpi = false } = tx.raw_sms ? parseSms(tx.raw_sms) : {};
    return suggestCategory({ merchant: name, merchantKey: merchantKey(name), direction: dir, raw: tx.raw_sms || '', instrumentType, viaUpi },
      ctx.rules, ctx.categories).category?.id ?? null;
  }

  // "Last time: Groceries · SBI Credit Card · #veg  [Apply]" when this merchant was saved before
  function updateSuggestion() {
    const key = merchantKey(merchant.value.trim());
    let last = key ? ctx.history.lastByMerchant.get(ruleKey(key, dir)) : null;
    if (last && last.id === tx.id) last = null;
    if (last) last = {                       // leave out a category or method that has since been deleted or archived
      ...last,
      category_id: ctx.categories.some(c => c.id === last.category_id) ? last.category_id : null,
      payment_method_id: ctx.methods.some(m => m.id === last.payment_method_id) ? last.payment_method_id : null,
    };
    suggestion = lastTimeSuggestion(last, { category_id: category.value, payment_method_id: selectedMethodId(), tags: tags.get() });
    const parts = suggestion && [ctx.categories.find(c => c.id === suggestion.category_id)?.name,
                                 ctx.methods.find(m => m.id === suggestion.payment_method_id)?.name,
                                 ...suggestion.tags.map(t => '#' + t)].filter(Boolean);
    suggest.hidden = !parts?.length;
    if (suggest.hidden) { stripKey = ''; return; }
    // Redrawing while a tap is in flight (the merchant box losing focus does that) would swallow the tap
    if (parts.join(' · ') === stripKey) return;
    stripKey = parts.join(' · ');
    mount(suggest,
      h('span', {}, h('strong', {}, 'Last time: '), stripKey),
      h('button', { type: 'button', class: 'mini', onmousedown: e => e.preventDefault(), onclick: apply }, 'Apply'));
  }

  function apply() {
    const s = suggestion;
    if (!s) return;
    if (s.category_id && s.category_id !== category.value) { category.set(s.category_id); categoryTouched = true; stamp(categoryFieldEl); }
    if (s.payment_method_id && s.payment_method_id !== selectedMethodId()) {
      method.value = s.payment_method_id;
      methodName.hidden = true;
      chip?.remove(); chip = null;
      stamp(methodField);
    }
    const key = list => list.map(t => t.toLowerCase()).sort().join('|');
    if (s.tags.length && key(s.tags) !== key(tags.get())) { tags.set(s.tags); stamp(tagsFieldEl); }
    syncMethodButtons();
    mark();
    updateSuggestion();
  }

  async function afterMethodChange(id) {
    methodTouched = true;
    await loadContext();
    chip?.remove(); chip = null;
    methodName.hidden = true;
    method.value = '';
    tx.payment_method_id = id;
    drafts.forEach(c => c !== self && c.refresh());
    refresh();
  }

  async function newMethod() {
    const seed = d.newMethod && (chip || method.value === NEW) ? { ...d.newMethod, keywords: [] } : {};   // start from the card the SMS named
    const row = await editMethod(seed);
    if (row) await afterMethodChange(row.id);
  }

  async function editSelected() {
    const m = ctx.methods.find(x => x.id === method.value);
    if (!m) return;
    const row = await editMethod(m);
    if (row) await afterMethodChange(row.id);
  }

  async function saveNewMethod() {
    const id = await namedInSms(d.newMethod);
    toast(`Saved ${d.newMethod.name}`);
    await afterMethodChange(id);
  }

  // What the card says now, for the line that stands for it
  function brief() {
    return { amount: amountNow(), direction: dir, merchant: merchant.value.trim(), date: date.value || today(),
             category: ctx.categories.find(c => c.id === category.value)?.name ?? null,
             method: method.value && method.value !== OTHER ? method.selectedOptions[0].textContent : null };
  }

  const amountNow = () => { const n = Number(amount.value.replace(/[,₹\s]/g, '')); return n > 0 ? Math.round(n * 100) / 100 : null; };

  // Opens the list of categories. False when you close it without choosing.
  async function chooseCategory() {
    const c = await pickCategory({ categories: ctx.categories, catUse: ctx.history.catUse, current: category.value, kind: dir === 'credit' ? 'income' : 'expense' });
    if (!c?.id) return false;
    await loadContext();                     // it may be a new one
    category.set(c.id);
    categoryTouched = true;
    return true;
  }

  // Saves what the card says. Gives { row, steps }, and undo(steps) takes it back. Null when it could not be saved.
  async function commit(quiet = false) {
    if (busy) return null;
    busy = true;
    try { return await write(quiet); } finally { busy = false; }
  }

  async function write(quiet) {
    const amt = amountNow();
    if (!amt) { if (!quiet) { amount.focus(); toast('Enter the amount'); } return null; }
    const own = await owner();
    const name = merchant.value.trim() || null;
    const methodId = method.value === OTHER ? await methodByName(methodName.value) : method.value === NEW ? await namedInSms(d.newMethod) : selectedMethodId();
    const row = {
      ...tx,
      amount: amt, direction: dir, occurred_on: date.value || today(),
      merchant: name, merchant_key: merchantKey(name),
      payment_method_id: methodId, category_id: category.value || null,
      notes: notes.value.trim() || null,
      tags: tags.get(),
      commitment_id: partOf.value || null,
      deleted_at: null,
    };
    let saved, before = null;
    if (row.id) {
      before = await db.transactions.get(row.id);
      saved = await saveRow('transactions', row);                       // editing a saved entry
    } else {
      if (!(await getMeta('keepRawSms', true))) row.raw_sms = null;
      if (row.fingerprint) {
        // "Save anyway", or a refund next to its payment: its own fingerprint, so both are kept
        if (d.dup || live(await db.transactions.where('fingerprint').equals(row.fingerprint).toArray()).length) row.fingerprint += '#' + crypto.randomUUID().slice(0, 8);
        // Same SMS saved on two devices before they sync -> same id -> one row
        before = await db.transactions.get(await stableId(`${own}:tx:${row.fingerprint}`)) ?? null;     // may be there, deleted
        saved = await saveStable('transactions', own, `:tx:${row.fingerprint}`, row);
      } else {
        saved = await saveRow('transactions', row);
      }
    }
    return { row: saved, steps: [{ table: 'transactions', id: saved.id, before }, ...await learn(saved, d.suggestedCategoryId, own), ...await learnPayee(saved, before)] };
  }

  async function remove() {
    await deleteEntry(tx);
    onDone(null);
  }

  paintDir();
  refresh();
  return self;
}

// A payment method typed by name: reuse the one with that name, or create it (Cash -> cash, anything else -> wallet)
async function methodByName(name) {
  name = name.trim().replace(/\s+/g, ' ');
  if (!name) return null;
  const hit = (await liveRows('payment_methods')).find(m => m.name.toLowerCase() === name.toLowerCase());
  if (hit) return hit.id;
  const m = await saveRow('payment_methods', { name, type: /cash/i.test(name) ? 'cash' : 'wallet' });
  await loadContext();
  drafts.forEach(c => c.refresh());
  return m.id;
}

// The card or account that an SMS names. It may have been saved from another SMS by now.
async function namedInSms(m) {
  const hit = (await liveRows('payment_methods')).find(x => x.last4 && x.last4 === m.last4 && x.bank === m.bank);
  if (hit) return hit.id;
  const { id, ...row } = m;
  const saved = await saveRow('payment_methods', { ...row, last4: /^\d{4}$/.test(m.last4 ?? '') ? m.last4 : null, keywords: [] });   // the server takes nothing else
  await loadContext();
  drafts.forEach(c => c.refresh());
  return saved.id;
}

// Learning step: a merchant's category (and method) is remembered, so its next SMS is filled in.
// Gives the steps that undo() needs to forget it again.
async function learn(tx, suggestedId, own) {
  if (!tx.merchant_key || !tx.category_id) return [];
  const category = await db.categories.get(tx.category_id);
  if ([CASHBACK, REFUNDS, LENDING].some(role => hasRole(category, role))) return [];     // says nothing about the next purchase there, or the next payment to a friend
  const key = ruleKey(tx.merchant_key, tx.direction);        // money in and money out are learned apart
  const rule = live(await db.merchant_rules.where('merchant_key').equals(key).toArray())[0];
  if (rule && rule.category_id === tx.category_id && tx.category_id === suggestedId
      && (!tx.payment_method_id || rule.payment_method_id === tx.payment_method_id)) return [];   // nothing new
  const id = await stableId(`${own}:rule:${key}`), before = await db.merchant_rules.get(id) ?? null;
  await saveStable('merchant_rules', own, `:rule:${key}`, {
    merchant_key: key, category_id: tx.category_id,
    payment_method_id: tx.payment_method_id ?? rule?.payment_method_id ?? null,
    hits: (rule?.hits ?? 0) + 1, deleted_at: null,
  });
  return [{ table: 'merchant_rules', id, before }];
}

// You said that this SMS is the rent: next month its name is enough
async function learnPayee(tx, before) {
  const was = before?.deleted_at ? null : before?.commitment_id;                // undone, and now saved again
  const c = tx.commitment_id && tx.commitment_id !== was && tx.source === 'sms' && tx.direction === 'debit' && tx.merchant_key ? await db.commitments.get(tx.commitment_id) : null;
  return c && isRegular(c) && c.payee_key !== tx.merchant_key ? saveMany([{ table: 'commitments', row: { id: c.id, payee: tx.merchant, payee_key: tx.merchant_key } }]) : [];
}

// ---- Saved entries, for the List screen -------------------------------------------

async function toCredit(tx) {
  const steps = await addToCredit(tx);
  if (steps) toast('Added to Credit', { undo: () => undo(steps) });
}

export async function deleteEntry(tx) {
  const before = await db.transactions.get(tx.id);
  await softDelete('transactions', tx.id);
  toast('Deleted', { undo: () => undo([{ table: 'transactions', id: tx.id, before }]) });
}

// Another category for a saved entry. False when you close the list without choosing.
export async function changeCategory(tx) {
  await loadContext();
  const c = await pickCategory({ categories: ctx.categories, catUse: ctx.history.catUse, current: tx.category_id, kind: tx.direction === 'credit' ? 'income' : 'expense' });
  if (!c || c.id === (tx.category_id ?? '')) return false;
  const before = await db.transactions.get(tx.id);
  const row = await saveRow('transactions', { ...before, category_id: c.id || null });
  const steps = [{ table: 'transactions', id: tx.id, before }, ...await learn(row, before.category_id, await owner())];
  toast(`${row.merchant || money(row.amount)} · ${c.name || 'No category'}`, { undo: () => undo(steps) });
}

// List screen: tap a row to edit it in the same card
export async function openEditor(tx) {
  await loadContext();
  const dlg = h('dialog', { class: 'editor' });
  const card = draftCard({ tx: { ...tx }, auto: {}, suggestedCategoryId: tx.category_id }, { editing: true, onDone: saved => {
    dlg.close();
    if (saved) toast(savedAs(saved.row), { undo: () => undo(saved.steps) });
  } });
  dlg.append(card.el);
  dlg.addEventListener('close', () => dlg.remove());
  document.body.append(dlg);
  dlg.showModal();
}
