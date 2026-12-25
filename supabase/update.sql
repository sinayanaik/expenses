-- Run once in Supabase → SQL Editor, in a project that was set up before January 2027. Run it again when the app asks for it:
-- the last part is new. What is there already stays as it is. New projects have all of this from schema.sql.
--
-- It lets your devices share more. Until then everything else syncs, and these things stay on the device that has them.

-- 1. What each account has, a card's limit and bill day, and which account a debit card or UPI takes its money from
alter table payment_methods
  add column if not exists balance      numeric(12,2),        -- what it had, or what you owed on a credit card, ...
  add column if not exists balance_at   timestamptz,          -- ... at this moment
  add column if not exists credit_limit numeric(12,2),
  add column if not exists bill_day     int check (bill_day between 1 and 31),
  add column if not exists pays_from    uuid references payment_methods(id);

-- 2. Reminders: bills, loan instalments and autopay that are still to be paid
create table if not exists reminders (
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
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now(),
  deleted_at  timestamptz
);
create index if not exists reminders_user_id_updated_at_idx on reminders (user_id, updated_at);
create or replace trigger trg_rem_updated before insert or update on reminders for each row execute function set_updated_at();
alter table reminders enable row level security;
drop policy if exists own_rows on reminders;
create policy own_rows on reminders for all using (user_id = auth.uid()) with check (user_id = auth.uid());
grant select, insert, update, delete on reminders to authenticated;

-- 3. When a card's bill is to be paid, cards that share one limit, and which card a bill that you typed in belongs to
alter table payment_methods
  add column if not exists due_day      int check (due_day between 1 and 31),    -- on this day of the month, ...
  add column if not exists due_after    int check (due_after between 1 and 60),  -- ... or so many days after the bill was made
  add column if not exists limit_from   uuid references payment_methods(id);
alter table reminders
  add column if not exists payment_method_id uuid references payment_methods(id),
  add column if not exists billed_on    date;                 -- the day a card bill was made

-- 4. Rent, loans, purchases on EMI, and money borrowed or lent. What an entry or a single month belongs to, and pay later accounts
create table if not exists commitments (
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
create index if not exists commitments_user_id_updated_at_idx on commitments (user_id, updated_at);
create or replace trigger trg_com_updated before insert or update on commitments for each row execute function set_updated_at();
alter table commitments enable row level security;
drop policy if exists own_rows on commitments;
create policy own_rows on commitments for all using (user_id = auth.uid()) with check (user_id = auth.uid());
grant select, insert, update, delete on commitments to authenticated;
alter table payment_methods add column if not exists pay_later boolean;
alter table transactions    add column if not exists commitment_id uuid references commitments(id);
alter table reminders       add column if not exists commitment_id uuid references commitments(id);

-- 5. What a card bill has and your entries do not: that you said it can stay so
alter table reminders add column if not exists gap_ok numeric(12,2);

notify pgrst, 'reload schema';                                -- the API learns of it at once
