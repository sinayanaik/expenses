-- Run once in Supabase → SQL Editor.

-- 1. Server sets updated_at on every write (the sync cursor depends on it)
create or replace function set_updated_at() returns trigger
language plpgsql as $$
begin
  new.updated_at = clock_timestamp();   -- unique per row, safe as a sync cursor
  return new;
end $$;

-- 2. Payment methods: cards, accounts, UPI apps, cash
create table payment_methods (
  id          uuid primary key,                       -- made on the device
  user_id     uuid not null default auth.uid() references auth.users on delete cascade,
  name        text not null,                          -- "SBI Credit Card"
  type        text not null check (type in ('credit_card','debit_card','bank_account','upi','wallet','cash')),
  bank        text,                                   -- "SBI"  (matches parser.bank)
  last4       text check (last4 ~ '^\d{4}$'),         -- "1046" (matches parser.last4)
  keywords    text[] not null default '{}',           -- extra hints, e.g. {'sbicard'}
  is_default  boolean not null default false,         -- preselected for manual entries
  archived    boolean not null default false,
  balance      numeric(12,2),                         -- what it had, or what you owed on a credit card, ...
  balance_at   timestamptz,                           -- ... at this moment. Later entries are added on the device
  credit_limit numeric(12,2),
  bill_day     int check (bill_day between 1 and 31),
  pays_from    uuid references payment_methods(id),   -- a debit card or UPI spends what this account has
  due_day      int check (due_day between 1 and 31),  -- a card's bill is to be paid on this day of the month, ...
  due_after    int check (due_after between 1 and 60),-- ... or so many days after it was made
  limit_from   uuid references payment_methods(id),   -- a card that shares the limit of this one
  pay_later    boolean,                               -- LazyPay, Simpl and the like: works as a credit card
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz
);

-- 3. Categories (one level of sub-categories)
create table categories (
  id          uuid primary key,
  user_id     uuid not null default auth.uid() references auth.users on delete cascade,
  name        text not null,
  kind        text not null default 'expense' check (kind in ('expense','income','transfer')),
  icon        text,
  color       text,
  parent_id   uuid references categories(id),
  sort_order  int not null default 0,
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz
);

-- 4. Commitments: what you have promised to pay besides card bills
create table commitments (
  id          uuid primary key,
  user_id     uuid not null default auth.uid() references auth.users on delete cascade,
  kind        text not null check (kind in ('fixed','loan','card_emi','borrowed','lent')),   -- fixed: rent, fees and the like
  name        text not null,                          -- "House rent", "Rahul"
  payee       text,                                   -- who gets it, as your bank writes it
  payee_key   text,                                   -- as in transactions.merchant_key
  amount      numeric(12,2) not null check (amount >= 0),    -- each time. Borrowed or lent: all of it
  price       numeric(12,2),                          -- of a card purchase that is paid in instalments
  every       int not null default 1 check (every between 1 and 12),   -- so many months from one to the next
  starts_on   date,                                   -- when the first one is due. Borrowed or lent: when it is to be paid back
  due_day     int check (due_day between 1 and 31),   -- the day of the month, also when the first month is shorter
  times       int check (times between 0 and 600),    -- how many from starts_on on, if it ends
  times_all   int check (times_all between 1 and 600),-- how many it was in all
  counts_from timestamptz,                            -- payments before this moment were for earlier months
  made_on     date,                                   -- when you borrowed or lent it, or turned the purchase into EMI
  payment_method_id uuid references payment_methods(id),     -- the account that it is paid from, or the card
  category_id uuid references categories(id),
  done_at     timestamptz,                            -- you said that it is settled
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz
);

-- 5. Transactions
create table transactions (
  id                 uuid primary key,
  user_id            uuid not null default auth.uid() references auth.users on delete cascade,
  amount             numeric(12,2) not null check (amount >= 0),
  direction          text not null default 'debit' check (direction in ('debit','credit')),
  occurred_on        date not null,
  merchant           text,                            -- as shown: "AMAZON PAY IN"
  merchant_key       text,                            -- normalised: "amazon pay"
  payment_method_id  uuid references payment_methods(id),
  category_id        uuid references categories(id),
  notes              text,
  tags               text[] not null default '{}',
  source             text not null default 'manual' check (source in ('sms','manual','import')),
  raw_sms            text,                            -- original message, re-parse later
  ref_no             text,                            -- UPI / txn reference
  fingerprint        text,                            -- duplicate guard
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  deleted_at         timestamptz,
  commitment_id      uuid references commitments(id), -- the rent, loan or person that this payment is for
  unique (user_id, fingerprint)
);

-- 6. Learned rules: merchant -> category (+ optional payment method)
create table merchant_rules (
  id                 uuid primary key,
  user_id            uuid not null default auth.uid() references auth.users on delete cascade,
  merchant_key       text not null,
  category_id        uuid references categories(id),
  payment_method_id  uuid references payment_methods(id),
  hits               int not null default 1,
  updated_at         timestamptz not null default now(),
  deleted_at         timestamptz,
  unique (user_id, merchant_key)
);

-- 7. Reminders: bills, loan instalments and autopay that are still to be paid
create table reminders (
  id          uuid primary key,
  user_id     uuid not null default auth.uid() references auth.users on delete cascade,
  kind        text not null check (kind in ('card','bill','loan','autopay')),
  payee       text,                                   -- "Airtel", "SBI Credit Card"
  payee_key   text,                                   -- "airtel", as in transactions.merchant_key
  amount      numeric(12,2),
  min_amount  numeric(12,2),                          -- the least you must pay on a card
  due_on      date not null,
  bank        text,
  last4       text,
  raw_sms     text,
  done_at     timestamptz,                            -- you marked it as paid. Otherwise the devices look at the transactions
  payment_method_id uuid references payment_methods(id), -- the card, when you typed the bill in. Otherwise its SMS says which
  billed_on   date,                                   -- the day a card bill was made
  commitment_id uuid references commitments(id),      -- one month of it that you changed or skipped
  gap_ok      numeric(12,2),                          -- a card bill has so much that your entries do not, and you said that it can stay so
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz
);

-- 8. Indexes for sync pulls and monthly views
create index on payment_methods (user_id, updated_at);
create index on categories      (user_id, updated_at);
create index on merchant_rules  (user_id, updated_at);
create index on transactions    (user_id, updated_at);
create index on reminders       (user_id, updated_at);
create index on commitments     (user_id, updated_at);
create index on transactions    (user_id, occurred_on desc);

-- 9. Triggers + Row Level Security
create trigger trg_pm_updated  before insert or update on payment_methods for each row execute function set_updated_at();
create trigger trg_cat_updated before insert or update on categories      for each row execute function set_updated_at();
create trigger trg_tx_updated  before insert or update on transactions    for each row execute function set_updated_at();
create trigger trg_mr_updated  before insert or update on merchant_rules  for each row execute function set_updated_at();
create trigger trg_rem_updated before insert or update on reminders       for each row execute function set_updated_at();
create trigger trg_com_updated before insert or update on commitments     for each row execute function set_updated_at();

alter table payment_methods enable row level security;
alter table categories      enable row level security;
alter table transactions    enable row level security;
alter table merchant_rules  enable row level security;
alter table reminders       enable row level security;
alter table commitments     enable row level security;

create policy own_rows on payment_methods for all using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy own_rows on categories      for all using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy own_rows on transactions    for all using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy own_rows on merchant_rules  for all using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy own_rows on reminders       for all using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy own_rows on commitments     for all using (user_id = auth.uid()) with check (user_id = auth.uid());

grant select, insert, update, delete on payment_methods, categories, transactions, merchant_rules, reminders, commitments to authenticated;

-- 10. Report view: monthly spend per category
create view monthly_category_spend with (security_invoker = on) as
select date_trunc('month', t.occurred_on)::date as month,
       c.name as category,
       sum(t.amount) filter (where t.direction = 'debit')  as spent,
       sum(t.amount) filter (where t.direction = 'credit') as received
from transactions t
left join categories c on c.id = t.category_id
where t.deleted_at is null
group by 1, 2;
