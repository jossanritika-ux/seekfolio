-- Job alerts are off until the user turns them on (CASL wants express, recorded consent).
-- New users get 'OFF'; users who already exist keep what they have (development data only).
-- alert_consent_at is when the user last chose a frequency other than OFF; it stays when they switch back
-- to OFF, and it is null for a user who never opted in (an alert is never sent to such a user).

ALTER TABLE users ALTER COLUMN alert_frequency SET DEFAULT 'OFF';
ALTER TABLE users ADD COLUMN alert_consent_at timestamptz;
