import { db, TABLES, saveStable, stableId, getMeta, setMeta } from './db.js';
import { CASHBACK, CARD_BILL, PEOPLE, hasRole } from './parser/resolve.js';

export const STARTER_CATEGORIES = [
  ['Groceries', 'expense'], ['Food & dining', 'expense'], ['Shopping', 'expense'], ['Transport', 'expense'],
  ['Fuel', 'expense'], ['Rent', 'expense'], ['Bills & utilities', 'expense'], ['Subscriptions', 'expense'],
  ['Entertainment', 'expense'], ['Health', 'expense'], ['Travel', 'expense'], ['Education', 'expense'],
  ['Personal care', 'expense'], ['Gifts', 'expense'], ['Transfers', 'transfer'],
  ['Salary', 'income'], [PEOPLE, 'income', PEOPLE], ['Refunds', 'income'],
  [CASHBACK, 'income', CASHBACK], [CARD_BILL, 'transfer', CARD_BILL],      // the third says what it is for, see hasRole()
];

const STARTER_METHODS = [
  [':pm:sbi-cc-1046', { name: 'SBI Credit Card', type: 'credit_card', bank: 'SBI', last4: '1046', is_default: true }],
];

// Starter categories and payment method, only when this device has none yet.
// Their ids are stableId(owner + ':cat:<name>'), so every device makes the same rows,
// and `seed: 1` makes sync insert them only where the server does not have them yet.
export async function ensureSeed(owner) {
  if (await db.categories.count()) return addNewStarters(owner);
  for (const [i, [name, kind, icon = null]] of STARTER_CATEGORIES.entries())
    await saveStable('categories', owner, `:cat:${name}`, { name, kind, icon, sort_order: i, seed: 1 });
  for (const [key, row] of STARTER_METHODS)
    await saveStable('payment_methods', owner, key, { ...row, seed: 1 });
}

// From people, cashback and card bills came later than the other starter categories. A device that has been in use gets them too,
// unless you have one like it. A deleted one is still in the table, so it does not come back.
async function addNewStarters(owner) {
  const all = await db.categories.toArray();
  for (const [i, [name, kind, role]] of STARTER_CATEGORIES.entries()) {
    if (!role || all.some(c => hasRole(c, role)) || all.some(c => c.stable_key === `:cat:${name}`)) continue;
    await saveStable('categories', owner, `:cat:${name}`, { name, kind, icon: role, sort_order: i, seed: 1 });
  }
}

const REFERENCES = ['category_id', 'payment_method_id', 'parent_id', 'pays_from'];   // columns with the id of another row

// First sign-in after using the app signed out: rows with stable ids made for
// 'local' get the ids they would have had for this account, and every reference
// to them follows. Rows with random ids need nothing, they are unique already.
export async function adoptLocalRows(uid) {
  if (!(await getMeta('hasLocalRows'))) return;
  const idMap = new Map();                   // computed first: crypto.subtle can't run inside a Dexie transaction
  for (const t of TABLES) {
    for (const r of await db[t].toArray()) {
      if (r.stable_key && r.id === await stableId('local' + r.stable_key))
        idMap.set(r.id, await stableId(uid + r.stable_key));
    }
  }
  const remap = id => idMap.get(id) ?? id;
  await db.transaction('rw', TABLES.map(t => db[t]), async () => {
    for (const t of TABLES) {
      for (const r of await db[t].toArray()) {
        const next = { ...r, id: remap(r.id) };
        for (const f of REFERENCES) if (r[f]) next[f] = remap(r[f]);
        if (['id', ...REFERENCES].every(f => next[f] === r[f])) continue;
        if (next.id !== r.id) await db[t].delete(r.id);
        await db[t].put({ ...next, dirty: 1 });
      }
    }
  });
  await setMeta('hasLocalRows', false);
}
