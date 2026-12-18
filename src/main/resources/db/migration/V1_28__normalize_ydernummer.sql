-- Ensret eksisterende ydernumre til kanonisk 6-cifret form med foranstillede nuller,
-- så de matcher ydernumre fra SF0830/CPR-opslag. Rører kun rent numeriske ydernumre
-- der faktisk ændres, og ingen andre identifikationstyper.
UPDATE recipient
SET identifier = LPAD(TRIM(LEADING '0' FROM identifier), 6, '0')
WHERE identifier_code = 'ydernummer'
  AND identifier REGEXP '^[0-9]+$'
  AND identifier <> LPAD(TRIM(LEADING '0' FROM identifier), 6, '0');
