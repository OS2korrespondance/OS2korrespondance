-- Filnavnene i en gruppe kommasepareres og blev hurtigt længere end 255 tegn
ALTER TABLE api_message MODIFY file_name TEXT NOT NULL;
