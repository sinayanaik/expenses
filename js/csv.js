// The spreadsheet export. Pure, and the same as android/core/.../Csv.kt: golden.json compares the two.
import { FLOW_LABEL, flowOf, paise } from './accounts.js';

export const TYPE_LABEL = { credit_card: 'Credit card', debit_card: 'Debit card', bank_account: 'Bank account', upi: 'UPI', wallet: 'Wallet', cash: 'Cash' };
const SOURCE_LABEL = { sms: 'SMS', manual: 'By hand', import: 'Import' };

// Characters nobody can see, which spreadsheets show as boxes or question marks: control codes, direction marks,
// zero-width spaces, broken halves of emoji. Not the joiners \u200c and \u200d, which Hindi and emoji need.
const INVISIBLE = /[\u0000-\u0008\u000e-\u001f\u007f-\u0084\u0086-\u009f\u00ad\u200b\u200e\u200f\u202a-\u202e\u2060-\u206f\ue000-\uf8ff\ufeff\ufff9-\ufffd]|[\ud800-\udbff](?![\udc00-\udfff])|(?<![\ud800-\udbff])[\udc00-\udfff]/g;

// One line, only characters you can read
export const plain = text => String(text ?? '').replace(INVISIBLE, '').replace(/[\s\u0085]+/g, ' ').trim();

// "HDFC Credit Card ••4321" -> "HDFC Credit Card 4321"
const accountName = name => plain(plain(name).replace(/•+/g, ''));

// Anyone can send you an SMS, and a spreadsheet runs text that starts like this as a formula. The quote mark makes it text.
const safe = text => /^[=+\-@]/.test(text) ? `'${text}` : text;

const cell = text => /[",]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text;
const rupees = p => `${Math.floor(p / 100)}.${String(p % 100).padStart(2, '0')}`;

// Oldest first. from, to: first and last day, or null for everything. Excel needs the mark at the start to read ₹ and हिन्दी.
export function toCsv({ rows, categories, methods, from = null, to = null, messages = true }) {
  const cat = new Map(categories.filter(c => !c.deleted_at).map(c => [c.id, c]));
  const acc = new Map(methods.filter(m => !m.deleted_at).map(m => [m.id, m]));
  const head = ['Date', 'Type', 'Money out', 'Money in', 'Merchant', 'Category', 'Account', 'Account type', 'Tags', 'Notes', 'Reference', 'Added from'];
  if (messages) head.push('Original message');
  const lines = rows.filter(t => (!from || t.occurred_on >= from) && (!to || t.occurred_on <= to))
    .map((t, i) => [t, i]).sort(([a, i], [b, j]) => (a.occurred_on < b.occurred_on ? -1 : a.occurred_on > b.occurred_on ? 1 : i - j))
    .map(([t]) => {
      const c = cat.get(t.category_id), m = acc.get(t.payment_method_id), amount = rupees(paise(t.amount)), ref = plain(t.ref_no);
      const line = [t.occurred_on, FLOW_LABEL[flowOf(t, c)], t.direction === 'credit' ? '' : amount, t.direction === 'credit' ? amount : '',
        safe(plain(t.merchant)), safe(plain(c?.name)), safe(accountName(m?.name)), TYPE_LABEL[m?.type] ?? '', safe((t.tags || []).map(plain).join('; ')),
        safe(plain(t.notes)), ref && `Ref ${ref}`,             // as a bare number Excel makes 5.29812E+11 of it
        SOURCE_LABEL[t.source] ?? ''];
      if (messages) line.push(safe(plain(t.raw_sms)));
      return line;
    });
  return '\ufeff' + [head, ...lines].map(l => l.map(cell).join(',') + '\r\n').join('');
}
