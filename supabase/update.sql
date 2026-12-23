-- Run once in Supabase → SQL Editor, in a project that was set up before January 2027, also when you ran accounts.sql before.
-- New projects have this from schema.sql. Running it again changes nothing.
--
-- It lets your devices share two things. Until then everything else syncs, and these stay on the device that has them.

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

notify pgrst, 'reload schema';                                -- the API learns of it at once
