-- Project codes are unique regardless of letter case and surrounding spaces. The typed case is
-- stored unchanged; only uniqueness ignores it.
--
-- No row is modified. If existing codes already conflict, this statement fails and the
-- migration is rolled back, leaving the data as it was. List conflicts beforehand with:
--   SELECT lower(btrim(code)), count(*) FROM projects GROUP BY 1 HAVING count(*) > 1;
--
-- The original uq_projects_code constraint is kept.
CREATE UNIQUE INDEX uq_projects_code_normalized ON projects (lower(btrim(code)));
