// Writes what the web app's parser reads from a set of SMS to a file the Android tests compare against,
// so both apps make the same fields, the same fingerprint and the same row ids for one SMS.
//   node tests/export-golden.mjs          rewrite the file (after changing the parser or the fixtures)
//   node tests/export-golden.mjs --check  fail when the file is out of date (CI runs this)
import { readFileSync, writeFileSync } from 'node:fs';
import { FIXTURES, TEST_CATEGORIES, TEST_METHODS } from './fixtures.js';
import { TODAY, MONTH, CATEGORIES, METHODS, ROWS, CYCLES, SAID_METHODS, SAID_ROWS, REFUND_ROWS, dayInIndia } from './money-cases.js';
import { OLD_LIST, LISTS, PAIRS, ENTRIES, RULES } from './tidy-cases.js';

const FILE = new URL('../android/core/src/test/resources/golden.json', import.meta.url);
const RECEIVED_ON = '2026-11-05';            // stands in for "today" when an SMS carries no date or no year

// The parser asks `new Date()` for today. Freeze it before anything calls it.
const RealDate = Date;
globalThis.Date = class extends RealDate {
  constructor(...a) { a.length ? super(...a) : super(`${RECEIVED_ON}T12:00:00`); }
};
const { readReminder, draftReminder, reminderKey, titleOf, alreadyAsked, newerWords } = await import('../js/reminders.js');
const { comingUp, madeBefore, dueAfter } = await import('../js/cards.js');
const { CARD_CASES, C_CATEGORIES, DAYS, SAME, cardAnswers } = await import('./card-cases.js');
const { COMMITMENT_CASES, GOES_ON, NOW, FIRST_DAYS, MONTH_DAYS, PAY_LATER, commitmentAnswers, goesOnAnswers, firstDayAnswers, monthDayAnswers } = await import('./commitment-cases.js');
const { RECEIVED, REMINDER_SMS, NOT_REMINDERS, REMINDERS, R_ROWS, R_METHODS, R_CATEGORIES, R_TODAY, AGAIN } = await import('./reminder-cases.js');
const { GAP_CASES, LIMIT_SMS, TAKEN_BACK } = await import('./gap-cases.js');
const { takenBack } = await import('../js/gaps.js');
const { parseSms, splitMessages, merchantKey, limitIn } = await import('../js/parser/parse.js');
const { buildHistory, purchaseOf } = await import('../js/history.js');
const { matchPaymentMethod, suggestCategory, ruleFor, fingerprint, SHORT_LIST, CASHBACK, CARD_BILL, PEOPLE } = await import('../js/parser/resolve.js');
const { BRANDS, PLACES, brandOf } = await import('../js/parser/brands.js');
const { flowOf, overview, billCycle, refundsOf } = await import('../js/accounts.js');
const { LINK_ROWS, MONTHS, linkedLines } = await import('./link-cases.js');
const { toCsv } = await import('../js/csv.js');
const { shorterList, mergedMethod, betterEntry, improvements, wrongRules, FIRST_OF } = await import('../js/tidy.js');

// Shapes the fixtures do not cover, mostly where two regex engines could disagree
const EXTRA_SMS = [
  'Paid Rs. 45 to Ramesh Kirana Store via UPI. Ref 612345678901',
  'Rs 500 debited from a/c **1234 on 05-Nov for NACH. Info: ACH/LIC OF INDIA/77.',
  'INR 1,200 spent using ICICI Bank Card XX9012 on 04-Nov-26 on IND*AMAZON. Avl Limit: INR 2,00,000.00.',
  '₹99 paid to netflix@icici from Kotak Bank a/c x4455. UPI Ref:612340000001',
  'Rs.250.00\u00a0spent on your\u00a0SBI Credit Card ending 1046 at CAFÉ MÜNCHEN on 03/11/26.',
  'आपके खाते XX1234 से Rs.75.50 debited 02-11-26 को UPI Ref 612345000001 -SBI',
  'Your a/c no. XXXXXXXX5678 is credited by Rs.10.00 on 2026-11-01 (IMPS Ref no 630512345678)-PNB',
  'Txn of INR 2,345.6 done on OneCard ending in 7788 at DECATHLON SPORTS INDIA on 31 Oct 2026',
  'Spent Rs.1800\nOn HDFC Bank Card 5566\nAt UBER INDIA SYSTEMS\nOn 2026-10-30:21:14:05\nNot You?',
  'Rs 5,00,000.00 credited to HDFC Bank A/c XX4321 on 01-11-26 from ACME TECHNOLOGIES PVT LTD. Avl bal INR 6,00,000',
  'Amt Sent Rs.60.00\nFrom HDFC Bank A/C *4321\nTo CHAI POINT\nOn 05-11\nRef 531234567890',
  'Cash withdrawal of Rs.2000 from ATM using Debit Card XX3344 on 29/10/2026. Avl Bal Rs.9,500.10 -Axis Bank',
  'Dear Customer, Rs.12.00 debited; SHARMA MEDICAL STORE credited. UPI:612345678999. ICICI Bank Acct XX900',
  'Received Rs.350.00 in your Kotak Bank AC X4455 from priya.k@okaxis on 28-10-26.UPI Ref:530199999999.',
  'Payment of Rs.4,500.00 received towards your SBI Credit Card ending 1046 on 27/10/26.',
  'Rs., paid to nobody',
  'No money here at all, only words from A FRIEND.',
  'Rs.15 paid on 9Nov25,14:20 to INDIAN OIL PETROL PUMP, ref AB12CD34EF',
  'You have done a UPI txn. Rs.500 sent to VPA 9876543210@ybl on 31Dec',
  'Rs.899.00 charged on Yes Bank card no. 4321 at www.1mg.com. Txn ID: 77889900112',
  'Refund of Rs.120.00 for your purchase from CROMA has been credited to your ICICI Bank Card XX9012 on 18-Oct-26.',
  'Rs 300 reversed to your HDFC Bank A/c XX4321 on 01-11-26 for failed txn. Ref 612345678902',
  'You have earned Rs.12 cashback on PAYTM. It has been added to your wallet.',
  'DEAR CARDMEMBER, PAYMENT OF Rs. 5000.00 RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH 1234 ON 12-10-2026. YOUR AVAILABLE LIMIT IS RS. 100000.00',
  'Rs 4500.00 debited from a/c **4321 on 12-10-26 to VPA cred.club@axisb (UPI Ref No 629812345678). -HDFC Bank',
  'INR 7,250.00 debited from your ICICI Bank Acct XX900 on 12-Oct-26 for HDFC credit card bill. UPI:612345678990',
  'Rs.99 debited from HDFC Bank Debit Card XX3344 at SBI CARDS on 12-10-26.',
  'Rs 250.00 debited from A/c XX4321 on 12-10-26. Info: UPI/P2M/612345678914/BLINKIT/HDFC. Clear Bal INR -120.50',
  'INR 25,000.00 credited to IndusInd Bank A/c XX5511 on 01-12-26 towards SALARY from ACME MOTORS. Available balance: ₹41,020.75',
  'Rs 60 sent to 9876543210@airtel from Federal Bank a/c XX7711 on 01-12-26, UPI 612345678915. Do not share your PIN',
  'Rs.70.00 paid at IND*RAILWAY CATERING on 01-12-26 using RBL Credit Card ending 9911. If this was not you call 02261156300',
  'IMPS/612345678916/RAVI KIRAN credited Rs.75 to Union Bank of India a/c XX8811 on 02-12-26',
  'Rs.80 sent via UPI to CENTRAL BANK STAFF CANTEEN from A/c XX2468 on 02-12-26 - slice',
];

// A bare UPI alert names no card, so the draft takes the method you used for that merchant before
const EXTRA_RULES = {
  'Paid Rs. 45 to Ramesh Kirana Store via UPI. Ref 612345678901':
    [{ merchant_key: 'ramesh kirana', category: 'Groceries', payment_method_id: 'pm-sbi' }],
};

const NAMES = [null, '', 'ZEPTO', 'AMAZON PAY IN', 'zomato@icici', 'UPI/BLINKIT/612345', 'Swiggy Instamart Pvt Ltd', 'CAFÉ MÜNCHEN',
  'Tata Power Delhi Distribution', 'www.1mg.com', 'Google India Digital Services', '  ', 'चाय वाला', 'Dr. Lal Path-Labs 24x7'];

// Every word of the table, alone and inside a longer name
const BRAND_WORDS = [...Object.values(BRANDS).flatMap(Object.values), ...Object.values(PLACES)].join('|').replaceAll('=', '').split('|').flatMap(w => [w.toUpperCase(), `x${w}y 12`]);

const IDS = ['', 'local:cat:Groceries', 'local:cat:Food & dining', 'local:pm:sbi-cc-1046', 'local:rule:amazon pay',
  '5f0c2a4e-8d53-4a4f-9d5b-2f6a0a4b1c11:tx:2026-10-26|1002.00|1046|zepto', 'चाय'];

const everySms = [...FIXTURES.map(f => ({ sms: f.sms, rules: f.rules || [] })), ...EXTRA_SMS.map(sms => ({ sms, rules: EXTRA_RULES[sms] || [] }))];
const joined = [
  FIXTURES.slice(0, 4).map(f => f.sms).join('\n\n'),
  FIXTURES.slice(0, 3).map(f => f.sms).join('\n \t\n'),
  'Rs.100.00 spent on card XX1111 at A STORE. INR 200.00 debited from a/c XX2222 for B. ₹300 credited to a/c XX3333 by C.',
  'short',
];

// Saved before these SMS came: money that comes back takes the category of its purchase
const PAST = [
  { id: 'bought', direction: 'debit', category: 'Groceries', ref_no: '612345678902', raw_sms: null },            // "Rs 300 reversed ..."
  { id: 'card bill', direction: 'debit', category: 'Shopping', ref_no: null, raw_sms: 'Rs.4,500.00 paid. UPI:612345678999' },
].map(({ category, ...t }) => ({ ...t, category_id: TEST_CATEGORIES.find(c => c.name === category).id, payment_method_id: null, merchant_key: null, tags: [],
  occurred_on: '2026-10-01', created_at: '2026-10-01T10:00:00.000Z' }));

// The web app's own fromSms(), taken from the source because add.js needs a browser to load
const addJs = readFileSync(new URL('../js/ui/add.js', import.meta.url), 'utf8');
const fromSmsSource = addJs.match(/async function fromSms\([\s\S]*?\n\}/)[0];
if (!addJs.includes('`:tx:${row.fingerprint}`')) throw new Error('js/ui/add.js makes the row id of a saved SMS in a new way: update this script');
async function draft(sms, rules) {
  const ctx = { methods: TEST_METHODS, categories: TEST_CATEGORIES, rules, history: buildHistory(PAST) };
  const fromSms = new Function('ctx', 'parseSms', 'matchPaymentMethod', 'suggestCategory', 'ruleFor', 'purchaseOf', 'fingerprint', 'findDuplicate',
    `${fromSmsSource}; return fromSms;`)(ctx, parseSms, matchPaymentMethod, suggestCategory, ruleFor, purchaseOf, fingerprint, async () => null);
  const { tx, newMethod, auto } = await fromSms(sms, true);
  return {
    amount: tx.amount == null ? null : tx.amount.toFixed(2), direction: tx.direction, date: tx.occurred_on, merchant: tx.merchant,
    methodId: tx.payment_method_id, newMethod: newMethod?.name ?? null, categoryId: tx.category_id, learned: auto.category_id === 'learned',
    ref: tx.ref_no, raw: tx.raw_sms, fingerprint: tx.fingerprint, rowId: await stableId(`local:tx:${tx.fingerprint}`),
  };
}

const withIds = ({ have, owe, accounts }) => ({ have, owe, accounts: accounts.map(({ account, entries, ...a }) => ({ id: account.id, entries: entries.map(t => t.id), ...a })) });

// From the source, because seed.js needs a browser to load too
const STARTERS = new Function('SHORT_LIST', 'CASHBACK', 'CARD_BILL', 'PEOPLE', 'FIRST_OF',
  `${readFileSync(new URL('../js/seed.js', import.meta.url), 'utf8').match(/const KINDS[\s\S]*?\n(?=const STARTER_METHODS)/)[0].replace('export ', '')}; return STARTER_CATEGORIES;`)(
  SHORT_LIST, CASHBACK, CARD_BILL, PEOPLE, FIRST_OF);

const golden = {
  note: 'Generated by tests/export-golden.mjs from the web app. Do not edit.',
  receivedOn: RECEIVED_ON,
  categories: TEST_CATEGORIES,
  methods: TEST_METHODS,
  past: PAST,
  sms: await Promise.all(everySms.map(async ({ sms, rules }) => {
    const p = parseSms(sms);
    const ruleRows = rules.map(r => ({ merchant_key: r.merchant_key, category_id: TEST_CATEGORIES.find(c => c.name === r.category).id,
      payment_method_id: r.payment_method_id ?? null }));
    const pm = matchPaymentMethod(p, TEST_METHODS);
    const cat = suggestCategory(p, ruleRows, TEST_CATEGORIES);
    return {
      sms, rules: ruleRows,
      expect: {
        amount: p.amount == null ? null : p.amount.toFixed(2), direction: p.direction, date: p.date, bank: p.bank,
        instrumentType: p.instrumentType, last4: p.last4, viaUpi: p.viaUpi, merchant: p.merchant, merchantKey: p.merchantKey,
        ref: p.ref, balance: p.balance?.toFixed(2) ?? null, limit: limitIn(sms)?.toFixed(2) ?? null, warnings: p.warnings, firstNames: p.seen.merchants, raw: p.raw, fingerprint: fingerprint(p),
        methodId: pm.method?.id ?? null, methodName: pm.method?.name ?? null, methodType: pm.method?.type ?? null, methodIsNew: pm.isNew,
        category: cat.category?.name ?? null, categorySource: cat.source,
      },
      draft: await draft(sms, ruleRows),
    };
  })),
  split: joined.map(text => ({ text, parts: splitMessages(text) })),
  brands: [...BRAND_WORDS, ...NAMES].map(name => ({ name, brand: brandOf(name)?.name ?? null, category: brandOf(name)?.category ?? null })),
  merchantKeys: NAMES.map(name => ({ name, key: merchantKey(name) })),
  money: {
    today: TODAY, month: MONTH, zone: 'Asia/Kolkata', categories: CATEGORIES, methods: METHODS, rows: ROWS,
    flows: ROWS.map(t => flowOf(t, CATEGORIES.find(c => c.id === t.category_id))),
    overview: withIds(overview({ methods: METHODS, categories: CATEGORIES, rows: ROWS, month: MONTH, today: TODAY, dayOf: dayInIndia })),
    said: { methods: SAID_METHODS, rows: SAID_ROWS, overview: withIds(overview({ methods: SAID_METHODS, categories: CATEGORIES, rows: SAID_ROWS, month: MONTH, today: TODAY, dayOf: dayInIndia })) },
    refunds: { rows: REFUND_ROWS, ...(({ back, purchase }) => ({ back: [...back].map(([id, paise]) => ({ id, paise })), purchase: [...purchase].map(([id, p]) => ({ id, purchase: p.id })) }))(
      refundsOf(REFUND_ROWS, id => CATEGORIES.find(c => c.id === id))) },
    cycles: CYCLES.map(([day, today]) => ({ day, today, ...billCycle(day, today) })),
    links: { rows: LINK_ROWS, months: MONTHS.map(m => linkedLines(...m)) },
    csv: toCsv({ rows: ROWS, categories: CATEGORIES, methods: METHODS }),
    csvOctober: toCsv({ rows: ROWS, categories: CATEGORIES, methods: METHODS, from: '2026-10-01', to: '2026-10-31', messages: false }),
  },
  tidy: {
    starters: STARTERS,
    lists: Object.entries(LISTS).map(([name, categories]) => ({ name, categories, plan: shorterList(categories) })),
    merged: PAIRS.map(([from, into]) => ({ from, into, result: mergedMethod(from, into) })),
    categories: OLD_LIST, rules: RULES,
    entries: ENTRIES.filter(t => !t.deleted_at).map(entry => ({ entry, patch: betterEntry(entry, RULES, OLD_LIST) })),
    wrongRules: wrongRules(improvements(ENTRIES, RULES, OLD_LIST), [], RULES, OLD_LIST).map(r => r.merchant_key),
  },
  reminders: {
    received: RECEIVED,
    read: [...REMINDER_SMS.map(([sms]) => sms), ...NOT_REMINDERS, ...everySms.map(s => s.sms)].map(sms => { const r = readReminder(sms, RECEIVED); return { sms, reminder: r && { ...r, key: reminderKey(r) }, draft: draftReminder(sms, RECEIVED) }; }),
    today: R_TODAY, zone: 'Asia/Kolkata', reminders: REMINDERS, rows: R_ROWS, methods: R_METHODS, categories: R_CATEGORIES,
    comingUp: comingUp({ reminders: REMINDERS, rows: R_ROWS, methods: R_METHODS, categories: R_CATEGORIES, today: R_TODAY, dayOf: dayInIndia })
      .map(({ reminder, account, state, paid, left, overdue }) => ({ id: reminder.id, title: titleOf({ reminder, account }), account: account?.id ?? null, state, paid, left, overdue })),
    again: AGAIN.map(([here, r]) => ({ here, r, asked: !!alreadyAsked(r, [here]), change: newerWords(here, r) })),
  },
  cards: { zone: 'Asia/Kolkata', categories: C_CATEGORIES, cases: [...CARD_CASES, ...GAP_CASES].map(c => ({ ...c, expect: cardAnswers(c) })), limits: LIMIT_SMS.map(([sms]) => ({ sms, left: limitIn(sms)?.toFixed(2) ?? null })), takenBack: TAKEN_BACK.map(([created_at, deleted_at]) => ({ created_at, deleted_at, yes: takenBack({ created_at, deleted_at }) })), days: DAYS.map(([card, day]) => ({ card, day, made: madeBefore(card, day), due: dueAfter(card, day) })),
    asked: SAME.map(([here, r, methods]) => ({ here, r, methods, asked: !!alreadyAsked(r, [here], methods), key: reminderKey(r), change: newerWords(here, r) })) },
  commitments: { zone: 'Asia/Kolkata', now: NOW, categories: C_CATEGORIES, cases: COMMITMENT_CASES.map(c => ({ ...c, expect: commitmentAnswers(c) })), goesOn: GOES_ON.map(name => ({ name, ...goesOnAnswers(name) })),
    firstDays: firstDayAnswers().map((from, i) => ({ day: FIRST_DAYS[i][0], kind: FIRST_DAYS[i][1], from })), monthDays: monthDayAnswers().map((is, i) => ({ date: MONTH_DAYS[i][0], day: MONTH_DAYS[i][1], shift: MONTH_DAYS[i][2], is })),
    payLater: PAY_LATER },
  stableIds: await Promise.all(IDS.map(async text => ({ text, id: await stableId(text) }))),
};

// Same steps as stableId() in js/db.js, which cannot be imported here because it loads Dexie from a CDN
async function stableId(text) {
  const src = readFileSync(new URL('../js/db.js', import.meta.url), 'utf8');
  const fn = src.match(/export async function stableId\(text\) \{[\s\S]*?\n\}/)[0].replace('export ', '');
  return new Function(`${fn}; return stableId;`)()(text);
}

const out = JSON.stringify(golden, null, 1) + '\n';
if (process.argv.includes('--check')) {
  let now = '';
  try { now = readFileSync(FILE, 'utf8'); } catch { /* missing counts as out of date */ }
  if (now !== out) {
    console.error('golden.json is out of date: run `node tests/export-golden.mjs` and commit the result.');
    process.exit(1);
  }
  console.log(`golden.json is up to date (${golden.sms.length} SMS)`);
} else {
  writeFileSync(FILE, out);
  console.log(`Wrote ${golden.sms.length} SMS to ${FILE.pathname}`);
}
