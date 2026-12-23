-- Run once in Supabase → SQL Editor, in a project that was set up before December 2026.
-- New projects have this from schema.sql. Running it again changes nothing.
--
-- It lets your devices share what each account has, a card's limit and bill day, and which account a debit card or UPI
-- takes its money from. Until then everything else syncs, and these stay on the device where you entered them.

alter table payment_methods
  add column if not exists balance      numeric(12,2),        -- what it had, or what you owed on a credit card, ...
  add column if not exists balance_at   timestamptz,          -- ... at this moment
  add column if not exists credit_limit numeric(12,2),
  add column if not exists bill_day     int check (bill_day between 1 and 31),
  add column if not exists pays_from    uuid references payment_methods(id);

notify pgrst, 'reload schema';                                -- the API learns of the new columns at once
