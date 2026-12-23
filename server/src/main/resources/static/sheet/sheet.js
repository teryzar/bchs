const header = document.querySelector('meta[name="csrf-header"]').content;
const token = document.querySelector('meta[name="csrf-token"]').content;
const status = document.getElementById('status');

function report(text, bad) {
    status.textContent = text;
    status.className = bad ? 'error' : 'ok';
}

async function save(input) {
    const value = input.value.trim();
    // для порожньої клітинки атрибута data-saved на сторінці немає
    const saved = input.dataset.saved || '';
    if (value === saved) {
        input.classList.remove('bad');
        return;
    }
    let response, result;
    try {
        response = await fetch('/sheet/cell', {
            method: 'POST',
            headers: {[header]: token},
            body: new URLSearchParams({
                personId: input.dataset.person,
                day: input.dataset.day,
                expected: saved,
                value
            })
        });
        result = await response.json();
    } catch (e) {
        input.classList.add('bad');
        report('Не збережено: немає зв’язку або сеанс завершився. Оновіть сторінку.', true);
        return;
    }
    const where = input.getAttribute('aria-label');
    if (response.ok) {
        input.value = input.dataset.saved = result.current;
        input.classList.remove('bad');
        report('Збережено', false);
    } else if (response.status === 409) {
        input.value = input.dataset.saved = result.current;
        input.classList.add('bad');
        report(`${where}: клітинку вже змінив хтось інший. Показано поточне значення.`, true);
    } else {
        input.classList.add('bad');
        report(result.status === 'UNKNOWN_CODE'
            ? `${where}: невідомий код «${value}», не збережено`
            : `${where}: не збережено`, true);
    }
}

const table = document.querySelector('table.sheet');
if (table) {
    // Збереження однієї клітинки чекає на попереднє, щоб «очікуване» значення було свіжим
    const queue = new WeakMap();
    table.addEventListener('change', e => {
        const input = e.target;
        queue.set(input, (queue.get(input) || Promise.resolve()).then(() => save(input)));
    });
    table.addEventListener('keydown', e => {
        const step = e.key === 'Enter' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowUp' ? -1 : 0;
        if (!step || !e.target.matches('input')) {
            return;
        }
        e.preventDefault();
        const column = [...table.querySelectorAll(`input[data-col="${e.target.dataset.col}"]`)];
        const next = column[column.indexOf(e.target) + step];
        if (next) {
            next.focus();
            next.select();
        } else {
            e.target.blur();
        }
    });
}
