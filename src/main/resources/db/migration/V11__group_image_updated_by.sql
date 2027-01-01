-- Offline sync: record who set the current group image (last-writer-wins attribution).
ALTER TABLE user_groups ADD COLUMN image_updated_by VARCHAR(40);
