-- What the fit rules read from a posting's text, saved so that the job list does not read every description.
-- A note is current while text_md5 matches the posting's text and rules matches the patterns' version.
CREATE TABLE job_signal (
    job_id         text    PRIMARY KEY REFERENCES job (id) ON DELETE CASCADE,
    rules          integer NOT NULL,
    text_md5       text    NOT NULL,
    years_required integer,
    skills         text    NOT NULL,
    sponsorship    text
);
