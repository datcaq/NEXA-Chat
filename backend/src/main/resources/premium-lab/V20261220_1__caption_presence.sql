-- Unknown legacy captions cannot be reconstructed from the text placeholder.
ALTER TABLE candidate_group_upload ADD COLUMN caption_present boolean;
ALTER TABLE candidate_group_upload ADD CONSTRAINT caption_only_on_link
 CHECK (caption_present IS NULL OR message_id IS NOT NULL);
