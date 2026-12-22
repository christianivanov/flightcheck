-- 20 fixtures of one league, one a day, each with odds for a home win, a draw and an away win.
INSERT INTO fixture (id, league, home_team, away_team, kick_off)
SELECT x, 'laliga', 'Home ' || x, 'Away ' || x, DATEADD(DAY, x, TIMESTAMP '2027-01-01 20:00:00')
FROM SYSTEM_RANGE(1, 20);

INSERT INTO odds (id, fixture_id, outcome, price)
SELECT (f.id - 1) * 3 + o.x, f.id, CASE o.x WHEN 1 THEN 'HOME' WHEN 2 THEN 'DRAW' ELSE 'AWAY' END, 1.5 + o.x
FROM fixture f CROSS JOIN SYSTEM_RANGE(1, 3) o;
