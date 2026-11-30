const API_BASE_URL = "http://localhost:8080";
const USER_ID = "u-user-1";

const form = document.querySelector("#reservation-form");
const lockerSelect = document.querySelector("#locker");
const sizeSelect = document.querySelector("#size");
const weightInput = document.querySelector("#weight");
const phoneInput = document.querySelector("#recipient-phone");
const result = document.querySelector("#reservation-result");
const button = form.querySelector('button[type="submit"]');

let submitting = false;
let lockers = [];
let currentAttempt = null;

function showMessage(message) {
    result.textContent = message;
}

async function requestJson(path, options = {}) {
    const response = await fetch(`${API_BASE_URL}${path}`, options);
    const text = await response.text();

    let data = null;

    try {
        data = JSON.parse(text);
    } catch {
    }

    if (!response.ok) {
        const error = new Error(
            data?.detail ||
            data?.title ||
            `Сервер повернув помилку ${response.status}.`
        );

        error.status = response.status;
        throw error;
    }

    if (data === null) {
        throw new Error("Сервер повернув неочікуваний формат відповіді.");
    }

    return { status: response.status, data };
}

async function loadLockers() {
    lockerSelect.disabled = true;
    button.disabled = true;

    lockerSelect.replaceChildren(
        new Option("Завантаження поштоматів…", "")
    );

    try {
        const { data } = await requestJson("/v1/lockers", {
            headers: {
                Accept: "application/json"
            }
        });

        if (
            !Array.isArray(data.items) ||
            data.items.some(locker =>
                typeof locker.id !== "string" ||
                typeof locker.address !== "string"
            )
        ) {
            throw new Error("Некоректний список поштоматів.");
        }

        lockers = data.items;

        lockerSelect.replaceChildren(
            new Option("Оберіть поштомат", "")
        );

        for (const locker of lockers) {
            lockerSelect.add(new Option(locker.address, locker.id));
        }

        if (lockers.length === 0) {
            showMessage("Поштоматів для бронювання поки немає.");
            return;
        }

        lockerSelect.disabled = false;
        button.disabled = false;

        showMessage("Оберіть поштомат і заповніть дані посилки.");
    } catch (error) {
        lockerSelect.replaceChildren(
            new Option("Не вдалося завантажити", "")
        );

        showMessage(
            `Не вдалося отримати поштомати. ${error.message}`
        );

        console.error(error);
    }
}

function formatExpiration(value, timeZone) {
    const date = new Date(value);

    if (Number.isNaN(date.getTime())) {
        throw new Error("Некоректний строк бронювання.");
    }

    return new Intl.DateTimeFormat("uk-UA", {
        dateStyle: "medium",
        timeStyle: "short",
        timeZone
    }).format(date);
}

form.addEventListener("submit", async (event) => {
    event.preventDefault();

    if (submitting || lockerSelect.disabled || !form.reportValidity()) {
        return;
    }

    const weight = Number(weightInput.value);
    const phone = phoneInput.value.trim();

    if (
        !Number.isSafeInteger(weight) ||
        weight < 1 ||
        weight > 2147483647
    ) {
        showMessage("Вкажіть цілу вагу від 1 до 2147483647 грамів.");
        return;
    }

    if (!phone) {
        showMessage("Вкажіть телефон отримувача.");
        return;
    }

    const request = {
        lockerId: lockerSelect.value,
        recipientPhone: phone,
        weightG: weight,
        size: sizeSelect.value
    };

    const body = JSON.stringify(request);

    if (currentAttempt?.body !== body) {
        currentAttempt = {
            body,
            key: crypto.randomUUID()
        };
    }

    submitting = true;

    const fields = [lockerSelect, sizeSelect, weightInput, phoneInput];

    fields.forEach(field => {
        field.disabled = true;
    });

    button.disabled = true;
    button.textContent = "Бронюємо…";
    showMessage("Очікуємо відповідь сервера…");

    try {
        const { status, data } = await requestJson("/v1/parcels", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                Accept: "application/json, application/problem+json",
                "X-User-Id": USER_ID,
                "Idempotency-Key": currentAttempt.key
            },
            body: currentAttempt.body
        });

        if (
            status !== 201 ||
            typeof data.id !== "string" ||
            typeof data.cellId !== "string" ||
            data.status !== "held" ||
            typeof data.expiresAt !== "string"
        ) {
            throw new Error("Неочікувана відповідь про бронювання.");
        }

        const locker = lockers.find(item => item.id === request.lockerId);
        const timeZone = locker?.tz || "UTC";
        const expiration = formatExpiration(data.expiresAt, timeZone);

        showMessage(
            "Бронювання створено!\n\n" +
            `Номер посилки: ${data.id}\n` +
            `Комірка: ${data.cellId}\n` +
            "Статус: заброньовано\n" +
            `Дійсне до: ${expiration} (${timeZone})`
        );

        currentAttempt = null;
    } catch (error) {
        const confirmedRejection =
            error.status >= 400 &&
            error.status < 500 &&
            error.status !== 408;

        if (confirmedRejection) {
            currentAttempt = null;
            showMessage(error.message);
        } else {
            showMessage(
                "Не вдалося підтвердити результат бронювання.\n" +
                "Воно могло бути створене. Перед новою заявкою " +
                "потрібно перевірити результат.\n" +
                "Повтор незміненої заявки на цій сторінці " +
                "використає той самий ключ операції."
            );
        }

        console.error(error);
    } finally {
        submitting = false;

        fields.forEach(field => {
            field.disabled = false;
        });

        button.disabled = false;
        button.textContent = "Забронювати комірку";
    }
});

loadLockers();