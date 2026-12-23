-- «ТЗ» замість «БП» у звіті «на 70»
ALTER TABLE position ADD COLUMN is_tz boolean NOT NULL DEFAULT false;
UPDATE position SET is_tz = true WHERE code IN ('Спектра', 'Самсунг');

-- Копія кожного сформованого файлу: що саме подавали, навіть якщо дані потім виправили
CREATE TABLE generated_report (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    report_date date        NOT NULL,
    file_name   text        NOT NULL,
    content     text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX generated_report_date_idx ON generated_report (report_date);
