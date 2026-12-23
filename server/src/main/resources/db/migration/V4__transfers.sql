-- person.home_division_id — перший підрозділ людини; кожне переведення діє з дати from_day
CREATE TABLE transfer (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id   bigint NOT NULL REFERENCES person (id),
    from_day    date   NOT NULL,
    division_id bigint NOT NULL REFERENCES division (id),
    UNIQUE (person_id, from_day)
);

-- Підрозділ людини на дату. 'infinity' дає останній, з урахуванням запланованих переведень.
CREATE FUNCTION home_division(pid bigint, on_day date) RETURNS bigint
    LANGUAGE sql STABLE AS
$$
    SELECT coalesce(
        (SELECT division_id FROM public.transfer
         WHERE person_id = pid AND from_day <= on_day ORDER BY from_day DESC LIMIT 1),
        (SELECT home_division_id FROM public.person WHERE id = pid))
$$;
