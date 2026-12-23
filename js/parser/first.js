// How earlier versions of this app read an SMS. Nothing here may ever change:
//  - fingerprint() decides the id of a saved SMS, so an SMS that is read again must give the same text as the first time
//  - an entry that still says what an earlier version read was not changed by you, so js/improve.js may correct it
// android/core/.../First.kt has the same.

const REF = /\b(?:UPI\s*)?(?:Ref(?:erence)?|Txn(?:\s*ID)?)\s*(?:no|num(?:ber)?|id)?\.?[:\s#]*(\d{6,}|[A-Z0-9]{8,})/i;

const AFTER_NAME = /\s+(?:has|have|is|was)\s+(?:been\s+)?(?:credited|debited|refunded|reversed|processed|received)\b.*$/i;
const OWN = /^(?:your|my|a\/c|acct|account)\b/i;
const cleanName = name => OWN.test(name) ? null : name.replace(AFTER_NAME, '') || null;

function merchantOf(s, direction, clean = x => x) {
  const END = String.raw`(?=\s+(?:on|via|ref\w*|UPI|Avl|Txn|has|is|was|credited|debited)\b|\.\s|\.?$)`;
  const toP = new RegExp(String.raw`\b(?:trf to|to)\s+(?!VPA\b)(.+?)` + END, 'i');
  const fromP = new RegExp(String.raw`\bfrom\s+(?!(?:your|a\/c)\b)(.+?)` + END, 'i');
  const patterns = [
    /\bat\s+(.+?)\s+on\s+\d/i,
    /\bat\s+(.+?)(?:\.|\s+Avl|\s+Txn|\s+Ref|$)/i,
    /\b(?:to|trf to)\s+VPA\s+(\S+?)(?:\s|$)/i,
    /;\s*([A-Z][A-Za-z0-9 .&'-]{1,40}?)\s+credited/,
    /\bInfo[:\s]+(.+?)(?:\.|$)/i,
    ...(direction === 'credit' ? [fromP, toP] : [toP, fromP]),
  ];
  for (const p of patterns) {
    const m = s.match(p);
    const name = m && clean(m[1].replace(/\s+/g, ' ').trim().replace(/[.,;:]+$/, ''));
    if (name || (m && clean !== cleanName)) return name;
  }
  return null;
}

export function firstKey(name) {
  if (!name) return null;
  let k = name.toLowerCase();
  if (k.includes('@')) k = k.split('@')[0];                          // VPA
  k = k.replace(/upi\/|\/.*$/g, '')                                 // UPI/BLINKIT/... -> blinkit
       .replace(/\b(pvt|private|ltd|limited|india|technologies|tech|retail|marketplace|payments?|services|online|com|www)\b/g, '')
       .replace(/[^a-z0-9]+/g, ' ').trim();
  return k.split(' ').slice(0, 2).join(' ') || null;
}

// s: the SMS on one line. words: the direction by its words alone, as the first version had it. direction: as version 0.1.43 had it.
export function firstReading(s, words, direction) {
  const first = merchantOf(s, words);
  return {
    ref: s.match(REF)?.[1] ?? null,
    merchantKey: firstKey(first),
    merchants: [first, merchantOf(s, direction, cleanName)],
  };
}
