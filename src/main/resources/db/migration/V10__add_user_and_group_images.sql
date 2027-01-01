-- Profile pictures for users and images for teams (user groups).
-- Stored inline as bytea: alpha-stage deployment has no object storage,
-- and uploads are client-resized to <=512px JPEG before they get here.

ALTER TABLE users ADD COLUMN avatar BYTEA;
ALTER TABLE users ADD COLUMN avatar_content_type VARCHAR(40);
ALTER TABLE users ADD COLUMN avatar_updated_at TIMESTAMP;

ALTER TABLE user_groups ADD COLUMN image BYTEA;
ALTER TABLE user_groups ADD COLUMN image_content_type VARCHAR(40);
ALTER TABLE user_groups ADD COLUMN image_updated_at TIMESTAMP;
