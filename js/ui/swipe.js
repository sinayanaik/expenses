// A row you can push aside with a finger or the mouse: to the right does one thing, to the left another.
import { h } from './dom.js';

const FAR = 0.35;                            // of the width of the row: let go beyond this and it happens
const FLICK = 0.5;                           // pixels per millisecond: a quick flick is enough too

// right, left: { label, className, run }, or no left. run() may be async; when it gives false, the row comes back.
// The row gets a "swiping" event when a push begins, so that it can forget about a long press.
export function swipeable(row, { right, left }) {
  const el = h('div', { class: 'swipe' },
    h('div', { class: 'swipe-back', 'aria-hidden': 'true' },
      h('span', { class: `to-right ${right.className || ''}` }, right.label), left && h('span', { class: `to-left ${left.className || ''}` }, left.label)),
    row);
  let start = null, dx = 0, pushed = false;

  const move = x => {
    if (!left && x < 0) x = 0;
    dx = x;
    row.style.transform = x ? `translateX(${x}px)` : '';
    el.dataset.to = x > 0 ? 'right' : x < 0 ? 'left' : '';
    el.classList.toggle('far', Math.abs(x) >= el.offsetWidth * FAR);
  };

  row.addEventListener('pointerdown', e => {
    if (e.button) return;
    start = { x: e.clientX, y: e.clientY, id: e.pointerId, at: e.timeStamp };
    pushed = false;
  });
  row.addEventListener('pointermove', e => {
    if (!start || e.pointerId !== start.id) return;
    const x = e.clientX - start.x, y = e.clientY - start.y;
    if (!pushed) {
      if (Math.abs(y) > 10 && Math.abs(y) > Math.abs(x)) { start = null; return; }     // scrolling
      if (Math.abs(x) < 10) return;
      pushed = true;
      row.setPointerCapture(e.pointerId);
      el.classList.add('moving');
      row.dispatchEvent(new Event('swiping'));
    }
    move(x);
  });
  const end = async e => {
    if (!start || e.pointerId !== start.id) return;
    const flick = Math.abs(dx) > 40 && Math.abs(dx) / (e.timeStamp - start.at) > FLICK;
    start = null;
    if (!pushed) return;
    el.classList.remove('moving');
    if (e.type === 'pointercancel' || !dx || !(flick || el.classList.contains('far'))) return move(0);
    const side = dx > 0 ? right : left;
    move(Math.sign(dx) * el.offsetWidth);
    if (await side.run() === false) move(0);
  };
  el.reset = () => move(0);                  // for a row that comes back after Undo
  row.addEventListener('pointerup', end);
  row.addEventListener('pointercancel', end);
  // Letting go after a push is not a tap
  row.addEventListener('click', e => { if (pushed) { pushed = false; e.preventDefault(); e.stopImmediatePropagation(); } }, true);
  return el;
}
