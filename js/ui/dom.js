// Tiny helpers shared by the screens

// h('button', { class: 'primary', onclick: save }, 'Save')
export function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false || k === 'value') continue;
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (k === 'class') el.className = v;
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k in el && typeof v !== 'string') el[k] = v;   // checked, selected, disabled…
    else el.setAttribute(k, v === true ? '' : v);
  }
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  if (attrs?.value != null) el.value = attrs.value;          // after children, so a <select> has its options
  return el;
}

export const $ = (sel, root = document) => root.querySelector(sel);

// Replace an element's content; children are flattened and empty ones skipped, as in h()
export const mount = (el, ...children) =>
  el.replaceChildren(...children.flat(Infinity).filter(c => c != null && c !== false));

const inr = new Intl.NumberFormat('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
export const money = n => (n < 0 ? '−' : '') + '₹' + inr.format(Math.abs(Number(n) || 0));
export const fromPaise = p => money(p / 100);

export const today = () => new Date().toLocaleDateString('en-CA');   // local YYYY-MM-DD

export const monthKey = (d = today()) => d.slice(0, 7);              // '2026-10'

export function shiftMonth(month, delta) {
  const [y, m] = month.split('-').map(Number);
  const d = new Date(y, m - 1 + delta, 1);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
}

export const monthLabel = month =>
  new Date(`${month}-01T00:00:00`).toLocaleDateString('en-IN', { month: 'long', year: 'numeric' });

export const dayLabel = date =>
  new Date(`${date}T00:00:00`).toLocaleDateString('en-IN', { weekday: 'short', day: 'numeric', month: 'short' });

export const shortDate = date => new Date(`${date}T00:00:00`).toLocaleDateString('en-IN', { day: 'numeric', month: 'short', ...(date.slice(0, 4) !== today().slice(0, 4) && { year: 'numeric' }) });

// "November", with the year when it is not this one
export const shortMonth = month => new Date(`${month}-01T00:00:00`).toLocaleDateString('en-IN', { month: 'long', ...(month.slice(0, 4) !== today().slice(0, 4) && { year: 'numeric' }) });

export const plural = (n, one, many) => `${n} ${n === 1 ? one : many}`;
export const entriesLabel = n => plural(n, 'entry', 'entries');

// "₹500.00 more than in November"
export const changeNote = ({ paise, before }, when) => !before ? `none in ${when}` : paise === before ? `the same as in ${when}` : `${fromPaise(Math.abs(paise - before))} ${paise > before ? 'more' : 'less'} than in ${when}`;

// Two words that belong together, at both ends of a line. With `see`, a tap opens the entries behind the sum.
export const sumLine = ({ label, value, note, cls = '', see }) => h(see ? 'button' : 'div', { class: `sum-line ${cls}`, ...(see && { type: 'button', onclick: see }) },
  h('span', { class: 'sum-label' }, label, note && h('small', {}, note)), h('span', { class: 'sum-value' }, value), see && h('span', { class: 'go', 'aria-hidden': 'true' }, '›'));

// A short message at the bottom, one at a time. With `undo` it has a button that takes the step back, and stays longer.
let shown = null;
export function toast(message, { undo, stay = 7000 } = {}) {
  shown?.remove();
  const el = shown = h('div', { class: 'toast', role: 'status' }, h('span', {}, message),
    undo && h('button', { type: 'button', onclick: async () => { el.remove(); await undo(); } }, 'Undo'));
  document.body.append(el);
  setTimeout(() => el.remove(), undo ? stay : 2500);
}

// Save a string as a file the user downloads
export function download(name, text, type) {
  const url = URL.createObjectURL(new Blob([text], { type }));
  const a = h('a', { href: url, download: name });
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// A modal form. fields: [{ name, label, type: 'text'|'select'|'checkbox', options: [[value, label]], note, show }]
// show(values): whether the field makes sense with what is entered so far. label can be a function of the values too.
// check(values): what is wrong with them, or null. more: shown below the fields. buttons: [[action, label, class]], next to Save. They give { action } and leave the values.
// Resolves to the entered values, or null when cancelled.
export function formDialog(title, fields, values = {}, { check, more, buttons = [] } = {}) {
  return new Promise(resolve => {
    const inputs = {}, shows = [];
    const entered = () => Object.fromEntries(Object.entries(inputs).map(([k, el]) => [k, el.type === 'checkbox' ? el.checked : el.value.trim()]));
    const form = h('form', { method: 'dialog', class: 'form' },
      h('h3', {}, title),
      fields.map(f => {
        let input;
        if (f.type === 'select') {
          input = h('select', { name: f.name },
            f.options.map(([v, l]) => h('option', { value: v, selected: String(values[f.name] ?? '') === String(v) }, l)));
        } else if (f.type === 'checkbox') {
          input = h('input', { type: 'checkbox', name: f.name, checked: !!values[f.name] });
        } else {
          input = h('input', { type: f.type ?? 'text', name: f.name, value: values[f.name] ?? '', placeholder: f.placeholder,
                               required: f.required, inputmode: f.inputmode, maxlength: f.maxlength, pattern: f.pattern, max: f.max });
        }
        inputs[f.name] = input;
        const label = h('span', {}, typeof f.label === 'string' ? f.label : '');
        const el = f.type === 'checkbox' ? h('label', { class: 'check' }, input, ' ', label) : h('label', {}, label, input, f.note && h('small', {}, f.note));
        if (f.show || typeof f.label !== 'string') shows.push(values => {
          if (f.show) { el.hidden = !f.show(values); input.disabled = el.hidden; }      // a hidden field must not hold up Save
          if (typeof f.label !== 'string') label.textContent = f.label(values);
        });
        return el;
      }),
      more,
      h('div', { class: 'actions' },
        buttons.map(([action, label, cls]) => h('button', { type: 'button', class: cls, onclick: () => dlg.close(`do ${action}`) }, label)),
        h('button', { type: 'button', onclick: () => dlg.close('cancel') }, 'Cancel'),
        h('button', { type: 'submit', class: 'primary', value: 'ok' }, 'Save')));
    const adapt = () => { const now = entered(); shows.forEach(fit => fit(now)); };
    form.addEventListener('input', adapt);
    form.addEventListener('submit', e => { const wrong = check?.(entered()); if (wrong) { e.preventDefault(); toast(wrong); } });
    adapt();
    const dlg = h('dialog', {}, form);
    dlg.addEventListener('close', () => {
      dlg.remove();
      if (dlg.returnValue.startsWith('do ')) return resolve({ action: dlg.returnValue.slice(3) });
      if (dlg.returnValue !== 'ok') return resolve(null);
      resolve(entered());
    });
    document.body.append(dlg);
    dlg.showModal();
  });
}
