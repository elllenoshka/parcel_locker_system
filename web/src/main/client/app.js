const API_BASE_URL = "http://localhost:8080";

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

function parseRetryAfter(value) {
    if (!value) {
        return null;
    }

    if (/^\d+$/.test(value.trim())) {
        return Number(value) * 1000;
    }

    const date = Date.parse(value);

    if (Number.isNaN(date)) {
        return null;
    }

    return Math.max(0, date - Date.now());
}

async function requestJson(path, options = {}) {
    const response = await fetch(`${API_BASE_URL}${path}`, {
        ...options,
        credentials: "include"
    });

    const text = await response.text();
    let data = null;

    if (text.trim()) {
        try {
            data = JSON.parse(text);
        } catch { }
    }

    if (!response.ok) {
        const error = new Error(
            data?.detail ||
            data?.title ||
            `Сервер повернув помилку ${response.status}.`
        );

        error.status = response.status;
        error.problem = data;
        error.retryAfterMs = parseRetryAfter(
            response.headers.get("Retry-After")
        );

        throw error;
    }

    if (response.status !== 204 && data === null) {
        throw new Error(
            "Сервер повернув неочікуваний формат відповіді."
        );
    }

    return {
        status: response.status,
        data,
        location: response.headers.get("Location"),
        retryAfterMs: parseRetryAfter(
            response.headers.get("Retry-After")
        )
    };
}

function canRetry(error) {
    if (
        error instanceof TypeError ||
        error.name === "AbortError"
    ) {
        return true;
    }

    if ([408, 429, 500, 502, 503, 504].includes(error.status)) {
        return true;
    }

    const processingMessages = [
        "This idempotency key is currently being processed.",
        "This idempotency key is already being processed.",
        "A request with this Idempotency-Key is still processing."
    ];

    return (
        error.status === 409 &&
        processingMessages.includes(error.problem?.detail)
    );
}

async function requestWithRetries(path, options = {}) {
    const maxAttempts = 4;
    const totalTimeoutMs = 20000;
    const attemptTimeoutMs = 5000;
    const deadline = performance.now() + totalTimeoutMs;

    let lastError;

    for (let attempt = 1; attempt <= maxAttempts; attempt++) {
        const remainingMs = deadline - performance.now();

        if (remainingMs <= 0) {
            break;
        }

        const controller = new AbortController();
        const timer = setTimeout(
            () => controller.abort(),
            Math.min(attemptTimeoutMs, remainingMs)
        );

        try {
            return await requestJson(path, {
                ...options,
                signal: controller.signal
            });
        } catch (error) {
            if (!canRetry(error)) {
                throw error;
            }

            lastError = error;
        } finally {
            clearTimeout(timer);
        }

        if (attempt === maxAttempts) {
            break;
        }

        const backoffMs = Math.min(
            500 * 2 ** (attempt - 1),
            4000
        );

        const jitterMs = Math.random() * backoffMs;

        const delayMs = Math.max(
            jitterMs,
            lastError.retryAfterMs ?? 0
        );

        if (delayMs >= deadline - performance.now()) {
            break;
        }

        await new Promise(resolve => setTimeout(resolve, delayMs));
    }

    const error = new Error(
        "Результат бронювання невідомий: " +
        "вичерпано кількість спроб або час очікування."
    );

    error.resultUnknown = true;
    error.cause = lastError;

    throw error;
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
        updateAuthUI();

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

    if (!currentUser || authBusy) {
        showMessage("Спочатку увійдіть до облікового запису.");
        return;
    }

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

    const request = {
        lockerId: lockerSelect.value,
        weightG: weight,
        size: sizeSelect.value
    };

    if (phone) {
        request.recipientPhone = phone;
    }

    const body = JSON.stringify(request);

    if (currentAttempt?.body !== body) {
        currentAttempt = {
            body,
            key: crypto.randomUUID()
        };
    }

    submitting = true;

    updateAuthUI();

    const fields = [lockerSelect, sizeSelect, weightInput, phoneInput];

    fields.forEach(field => {
        field.disabled = true;
    });

    button.disabled = true;
    button.textContent = "Бронюємо…";
    showMessage("Очікуємо відповідь сервера…");

    try {
        const { status, data } = await requestWithRetries("/v1/parcels", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                Accept: "application/json, application/problem+json",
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

        if (error.status === 401) {
            currentUser = null;

            loginMessage.textContent =
                "Сесія завершилася. Увійдіть знову.";

            showMessage(
                "Для продовження потрібно знову увійти."
            );
        } else if (confirmedRejection) {
            currentAttempt = null;
            showMessage(error.message);
        } else {
            showMessage(
                "Результат бронювання невідомий.\n" +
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

        updateAuthUI();
        button.textContent = "Забронювати комірку";
    }
});

const loginSection = document.querySelector("#login-section");
const accountSection = document.querySelector("#account-section");
const loginForm = document.querySelector("#login-form");
const loginInput = document.querySelector("#login");
const passwordInput = document.querySelector("#password");
const loginButton = document.querySelector("#login-button");
const logoutButton = document.querySelector("#logout-button");
const loginMessage = document.querySelector("#login-message");
const currentUserLabel = document.querySelector("#current-user");

let currentUser = null;
let authBusy = true;

const parcelsSection = document.querySelector("#parcels-section");
const refreshParcelsButton = document.querySelector("#refresh-parcels");
const parcelsMessage = document.querySelector("#parcels-message");
const parcelsList = document.querySelector("#parcels-list");

let parcelsLoading = false;
let parcelsController = null;

const pickupSection = document.querySelector("#pickup-operation-section");
const pickupMessage = document.querySelector("#pickup-operation-message");
const stopPickupButton = document.querySelector("#stop-pickup-waiting");

const pickupKeys = new Map();
let pickupController = null;

function clearPickupOperation() {
    pickupController?.abort();
    pickupController = null;
    pickupKeys.clear();

    pickupSection.hidden = true;
    pickupMessage.textContent = "";
    stopPickupButton.hidden = true;
}

function waitForPickupPoll(delayMs, signal) {
    return new Promise((resolve, reject) => {
        if (signal.aborted) {
            reject(new DOMException("Aborted", "AbortError"));
            return;
        }

        const onAbort = () => {
            clearTimeout(timer);
            reject(new DOMException("Aborted", "AbortError"));
        };

        const timer = setTimeout(() => {
            signal.removeEventListener("abort", onAbort);
            resolve();
        }, delayMs);

        signal.addEventListener("abort", onAbort, { once: true });
    });
}

async function startPickupOperation(parcelId) {
    if (!currentUser || authBusy || submitting || pickupController) {
        return;
    }

    if (!pickupKeys.has(parcelId)) {
        pickupKeys.set(parcelId, crypto.randomUUID());
    }

    const controller = new AbortController();
    pickupController = controller;

    const budgetMs = 60000;
    const deadline = performance.now() + budgetMs;
    let timedOut = false;
    let operationId = null;

    const timer = setTimeout(() => {
        timedOut = true;
        controller.abort();
    }, budgetMs);

    pickupSection.hidden = false;
    stopPickupButton.hidden = false;
    pickupMessage.textContent = "Запускаємо видачу коду…";
    updateAuthUI();

    try {
        let response = await requestJson(
            `/v1/parcels/${encodeURIComponent(parcelId)}/pickup-codes`,
            {
                method: "POST",
                headers: {
                    Accept: "application/json, application/problem+json",
                    "Idempotency-Key": pickupKeys.get(parcelId)
                },
                signal: controller.signal
            }
        );

        if (
            response.status !== 202 ||
            typeof response.data?.id !== "string" ||
            !response.location
        ) {
            throw new Error("Некоректна відповідь запуску операції.");
        }

        operationId = response.data.id;

        const operationPath =
            `/v1/operations/${encodeURIComponent(operationId)}`;

        const expectedUrl = new URL(operationPath, API_BASE_URL);
        const returnedUrl = new URL(response.location, API_BASE_URL);

        if (returnedUrl.href !== expectedUrl.href) {
            throw new Error("Сервер повернув неочікуваний Location.");
        }

        while (true) {
            if (pickupController !== controller) {
                return;
            }

            const operation = response.data;

            if (
                operation?.id !== operationId ||
                !["pending", "running", "succeeded", "failed"]
                    .includes(operation.status)
            ) {
                throw new Error("Некоректна відповідь про стан операції.");
            }

            const heading = `Операція: ${operationId}\n`;

            if (operation.status === "succeeded") {
                const result = operation.result;

                const resultText = result == null
                    ? "Сервер не повернув результат операції."
                    : typeof result === "string"
                        ? result
                        : JSON.stringify(result, null, 2);

                pickupMessage.textContent =
                    heading + "Операцію завершено.\n" + resultText;
                return;
            }

            if (operation.status === "failed") {
                const reason =
                    operation.errorMessage ||
                    operation.error?.detail ||
                    operation.error?.message ||
                    operation.result;

                const reasonText = reason == null
                    ? "Сервер не повідомив причину невдачі."
                    : typeof reason === "string"
                        ? reason
                        : JSON.stringify(reason, null, 2);

                pickupMessage.textContent =
                    heading + "Операція завершилася невдало.\n" +
                    reasonText;
                return;
            }

            pickupMessage.textContent = heading + (
                operation.status === "pending"
                    ? "Операція очікує оброблення…"
                    : "Операція виконується…"
            );

            const delayMs = Math.max(
                250,
                response.retryAfterMs ?? 2000
            );

            if (delayMs >= deadline - performance.now()) {
                pickupMessage.textContent =
                    heading +
                    "Наступне опитування виходить за межі часу очікування. " +
                    "Результат ще не отримано. Повторно натисніть " +
                    "«Отримати код», щоб продовжити перевірку.";
                return;
            }

            await waitForPickupPoll(delayMs, controller.signal);

            response = await requestJson(operationPath, {
                headers: {
                    Accept: "application/json, application/problem+json"
                },
                signal: controller.signal
            });
        }
    } catch (error) {
        if (pickupController !== controller) {
            return;
        }

        if (error.status === 401) {
            currentUser = null;
            currentAttempt = null;

            loginMessage.textContent =
                "Сесія завершилася. Увійдіть знову.";
        } else {
            const heading = operationId
                ? `Операція: ${operationId}\n`
                : "";

            if (error.name === "AbortError") {
                pickupMessage.textContent = heading + (
                        timedOut
                            ? "Час очікування вичерпано. "
                            : "Очікування зупинено. "
                    ) +
                    "Це не скасовує операцію на сервері. " +
                    "Повторно натисніть «Отримати код», " +
                    "щоб перевірити результат.";
            } else {
                pickupMessage.textContent =
                    heading +
                    `Не вдалося отримати результат. ${error.message}\n` +
                    "Повторне натискання «Отримати код» " +
                    "використає той самий ключ на цій сторінці.";
            }
        }
    } finally {
        clearTimeout(timer);

        if (pickupController === controller) {
            pickupController = null;
            stopPickupButton.hidden = true;
            updateAuthUI();
        }
    }
}

function clearParcels() {
    parcelsController?.abort();
    parcelsController = null;
    parcelsLoading = false;

    parcelsList.replaceChildren();
    parcelsMessage.textContent = "";
}

function renderParcels(items) {
    const statusLabels = {
        held: "заброньовано",
        dropped: "закладено",
        picked: "отримано",
        returned: "повернено",
        expired: "бронювання завершилося",
        cancelled: "скасовано"
    };

    const elements = items.map(parcel => {
        const item = document.createElement("li");

        item.textContent =
            `Посилка: ${parcel.id}\n` +
            `Поштомат: ${parcel.lockerId}\n` +
            `Комірка: ${parcel.cellId}\n` +
            `Розмір: ${parcel.size}\n` +
            `Вага: ${parcel.weightG} г\n` +
            `Статус: ${statusLabels[parcel.status] ?? parcel.status}`;

        if (
            parcel.status === "dropped" &&
            typeof currentUser?.phone === "string" &&
            currentUser.phone.length > 0 &&
            parcel.recipientPhone === currentUser.phone
        ) {
            const pickupButton = document.createElement("button");

            pickupButton.type = "button";
            pickupButton.dataset.pickupCode = "";
            pickupButton.textContent = "Отримати код";

            pickupButton.addEventListener("click", () => {
                startPickupOperation(parcel.id);
            });

            item.append(pickupButton);
        }

        return item;
    });

    parcelsList.replaceChildren(...elements);
}

async function loadAllParcels() {
    if (!currentUser || authBusy || submitting || parcelsLoading) {
        return;
    }

    const controller = new AbortController();
    parcelsController = controller;
    parcelsLoading = true;

    parcelsList.replaceChildren();
    parcelsMessage.textContent = "Завантажуємо посилки…";
    updateAuthUI();

    const parcels = new Map();
    const seenCursors = new Set();
    let cursor = null;
    let pageCount = 0;

    try {
        do {
            const params = new URLSearchParams({ limit: "20" });

            if (cursor !== null) {
                params.set("cursor", cursor);
            }

            const timer = setTimeout(() => controller.abort(), 10000);
            let data;

            try {
                ({ data } = await requestJson(
                    `/v1/parcels?${params}`,
                    { signal: controller.signal }
                ));
            } finally {
                clearTimeout(timer);
            }

            if (parcelsController !== controller) {
                return;
            }

            if (
                !Array.isArray(data?.items) ||
                !(
                    data.nextCursor === null ||
                    (
                        typeof data.nextCursor === "string" &&
                        data.nextCursor.length > 0
                    )
                ) ||
                data.items.some(parcel =>
                    !parcel ||
                    typeof parcel.id !== "string" ||
                    typeof parcel.lockerId !== "string" ||
                    typeof parcel.cellId !== "string" ||
                    typeof parcel.size !== "string" ||
                    typeof parcel.status !== "string" ||
                    !Number.isInteger(parcel.weightG)
                )
            ) {
                throw new Error("Некоректна відповідь зі списком посилок.");
            }

            for (const parcel of data.items) {
                parcels.set(parcel.id, parcel);
            }

            pageCount++;
            cursor = data.nextCursor;

            if (cursor !== null) {
                if (seenCursors.has(cursor)) {
                    throw new Error(
                        "Сервер повернув повторний курсор сторінки."
                    );
                }

                seenCursors.add(cursor);
            }

            parcelsMessage.textContent =
                `Завантажено сторінок: ${pageCount}. ` +
                `Посилок: ${parcels.size}.`;
        } while (cursor !== null);

        renderParcels([...parcels.values()]);

        parcelsMessage.textContent = parcels.size === 0
            ? "Доступних посилок поки немає."
            : `Завантажено всі сторінки: ${pageCount}. ` +
            `Усього посилок: ${parcels.size}.`;
    } catch (error) {
        if (parcelsController !== controller) {
            return;
        }

        if (error.status === 401) {
            currentUser = null;
            currentAttempt = null;

            loginMessage.textContent =
                "Сесія завершилася. Увійдіть знову.";
        } else {
            parcelsMessage.textContent = error.name === "AbortError"
                ? "Час очікування вичерпано. Оновіть список ще раз."
                : `Не вдалося завантажити всі посилки. ${error.message}`;
        }
    } finally {
        if (parcelsController === controller) {
            parcelsController = null;
            parcelsLoading = false;
            updateAuthUI();
        }
    }
}

function updateAuthUI() {
    const loggedIn = currentUser !== null;

    parcelsSection.hidden = !loggedIn;

    if (!loggedIn) {
        clearParcels();
        clearPickupOperation();
    }

    refreshParcelsButton.disabled =
        authBusy || submitting || parcelsLoading ||
        pickupController !== null;

    parcelsList.querySelectorAll("[data-pickup-code]")
        .forEach(pickupButton => {
            pickupButton.disabled =
                authBusy || submitting || parcelsLoading ||
                pickupController !== null;
        });

    loginSection.hidden = loggedIn;
    accountSection.hidden = !loggedIn;

    loginButton.disabled = authBusy || submitting;
    logoutButton.disabled = authBusy || submitting;

    button.disabled =
        authBusy ||
        submitting ||
        !loggedIn ||
        lockerSelect.disabled;

    if (loggedIn) {
        const role = currentUser.role === "staff"
            ? "персонал"
            : "користувач";

        currentUserLabel.textContent =
            `${currentUser.name} (${role})`;
    } else {
        currentUserLabel.textContent = "";
    }
}

async function getCurrentUser() {
    const { data } = await requestJson("/v1/me");

    if (
        typeof data.id !== "string" ||
        typeof data.login !== "string" ||
        typeof data.name !== "string" ||
        !["user", "staff"].includes(data.role)
    ) {
        throw new Error("Некоректна відповідь із даними користувача.");
    }

    return data;
}

async function checkSession() {
    authBusy = true;
    updateAuthUI();
    loginMessage.textContent = "Перевіряємо сесію…";

    try {
        currentUser = await getCurrentUser();
        loginMessage.textContent = "";
    } catch (error) {
        currentUser = null;

        if (error.status === 401) {
            loginMessage.textContent =
                "Увійдіть, щоб забронювати комірку.";
        } else if (error.status === 404) {
            loginMessage.textContent =
                "Маршрут /v1/me ще недоступний на сервері.";
        } else {
            loginMessage.textContent =
                `Не вдалося перевірити сесію. ${error.message}`;
        }
    } finally {
        authBusy = false;
        updateAuthUI();
    }
}

loginForm.addEventListener("submit", async (event) => {
    event.preventDefault();

    if (authBusy || submitting || !loginForm.reportValidity()) {
        return;
    }

    const login = loginInput.value.trim();

    if (!login) {
        loginMessage.textContent = "Вкажіть логін.";
        return;
    }

    authBusy = true;
    updateAuthUI();
    loginButton.textContent = "Входимо…";
    loginMessage.textContent = "Перевіряємо дані…";

    try {
        await requestJson("/v1/auth/login", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                Accept: "application/json, application/problem+json"
            },
            body: JSON.stringify({
                login,
                password: passwordInput.value
            })
        });

        currentUser = await getCurrentUser();

        loginMessage.textContent = "";
        showMessage(
            "Вхід виконано. Можна забронювати комірку."
        );
    } catch (error) {
        if (error.status === 401) {
            loginMessage.textContent = "Неправильний логін або пароль.";
        } else if (error.status === 404) {
            loginMessage.textContent =
                "Маршрут входу ще недоступний на сервері.";
        } else {
            loginMessage.textContent =
                `Не вдалося завершити вхід. ${error.message}`;
        }
    } finally {
        passwordInput.value = "";
        authBusy = false;
        loginButton.textContent = "Увійти";
        updateAuthUI();
    }
});

logoutButton.addEventListener("click", async () => {
    if (authBusy || submitting) {
        return;
    }

    authBusy = true;
    updateAuthUI();
    logoutButton.textContent = "Виходимо…";

    try {
        const { status } = await requestJson("/v1/auth/logout", {
            method: "POST"
        });

        if (status !== 204) {
            throw new Error("Неочікувана відповідь після виходу.");
        }

        currentUser = null;
        currentAttempt = null;

        loginMessage.textContent = "Ви вийшли з облікового запису.";
        showMessage("Увійдіть, щоб забронювати комірку.");
    } catch (error) {
        if (error.status === 401) {
            currentUser = null;
            currentAttempt = null;

            loginMessage.textContent =
                "Сесія завершилася. Увійдіть знову.";

            showMessage("Увійдіть, щоб забронювати комірку.");
        } else {
            showMessage(
                `Не вдалося підтвердити вихід. ${error.message}`
            );
        }
    } finally {
        authBusy = false;
        logoutButton.textContent = "Вийти";
        updateAuthUI();
    }
});

refreshParcelsButton.addEventListener("click", loadAllParcels);

stopPickupButton.addEventListener("click", () => {
    pickupController?.abort();
});

loadLockers();
checkSession();