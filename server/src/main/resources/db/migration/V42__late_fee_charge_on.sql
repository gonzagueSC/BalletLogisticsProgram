-- The day after which a warned fee is charged: the fee date, or later when the warning went out late (an old debt
-- when the rule was turned on), so a fee always follows its warning by the full warning period.
alter table late_fees add column charge_on date;
