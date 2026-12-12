-- Existing rows have no proof they were committed through the separated current SEND path.
ALTER TABLE group_candidate_text_messages
  ADD COLUMN current_send boolean NOT NULL DEFAULT false;
