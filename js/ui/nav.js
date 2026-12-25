// Steps from one screen into another, which the Back button of the browser takes back.
let screen = null;                           // { go(view), current() }, from js/app.js
let level = 0;                               // how many steps in
const ways = [];                             // for each of them, where it came from

export function startNav(app) {
  screen = app;
  history.scrollRestoration = 'manual';      // screens fill themselves from the database, so the browser would scroll too early
  history.replaceState({ level: 0 }, '');
  addEventListener('popstate', async e => {
    const to = e.state?.level ?? 0;
    let from = null;
    while (level > to) { const way = ways[level--]; if (way) { way.back?.(); from = way; } }
    level = to;
    if (!from) return;
    await screen.go(from.view);
    scrollTo(0, from.y);
  });
}

// back(): puts what the screens remember as it was
export function forward(view, back) {
  ways[++level] = { view: screen.current(), y: scrollY, back };
  history.pushState({ level }, '');
  return screen.go(view);
}

export const goBack = () => history.back();
