-- Afsenderens oprettelsestidspunkt på et modtaget bilag; protokollens trin 3.1.1.5 kræver det vist.
ALTER TABLE reference ADD COLUMN created DATETIME NULL;
