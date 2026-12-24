function resolveApiBaseUrl() {
    const fromGlobal = window.__APP_CONFIG__?.apiBaseUrl;
    const fromMeta = document
        .querySelector('meta[name="api-base-url"]')
        ?.getAttribute("content");
    const raw = (fromGlobal || fromMeta || "http://localhost:8080").trim();
    return raw.replace(/\/+$/, "");
}

const API_BASE_URL = resolveApiBaseUrl();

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

// Keep an uncertain reservation retry tied to the same authenticated user.
function reservationStorageKey(userId) {
    return `parcel-locker:reservation:${userId}`;
}

function restoreReservationAttempt(userId) {
    try {
        const saved = JSON.parse(sessionStorage.getItem(reservationStorageKey(userId)));
        return saved && typeof saved.body === "string" &&
        typeof saved.key === "string" ? saved : null;
    } catch {
        return null;
    }
}

function saveReservationAttempt(userId, attempt) {
    try {
        if (attempt) {
            sessionStorage.setItem(reservationStorageKey(userId), JSON.stringify(attempt));
        } else {
            sessionStorage.removeItem(reservationStorageKey(userId));
        }
    } catch {
        // Storage can be unavailable; in-page retries still work.
    }
}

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
        etag: response.headers.get("ETag"),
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
        const saved = restoreReservationAttempt(currentUser.id);
        currentAttempt = saved?.body === body
            ? saved
            : { body, key: crypto.randomUUID() };
    }
    saveReservationAttempt(currentUser.id, currentAttempt);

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
        saveReservationAttempt(currentUser.id, null);
    } catch (error) {
        const confirmedRejection =
            error.status >= 400 &&
            error.status < 500 &&
            error.status !== 408;

        if (error.status === 401) {
            const prevUserId = currentUser?.id;
            currentUser = null;
            currentAttempt = null;
            if (prevUserId) {
                saveReservationAttempt(prevUserId, null);
            }

            loginMessage.textContent =
                "Сесія завершилася. Увійдіть знову.";

            showMessage(
                "Для продовження потрібно знову увійти."
            );
        } else if (confirmedRejection) {
            currentAttempt = null;
            saveReservationAttempt(currentUser.id, null);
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
    button.textContent = "Забронювати комірку";

    fields.forEach(field => {
        field.disabled = false;
    });

    updateAuthUI();

    if (currentUser) {
        clearParcels();
        loadAllParcels();
    }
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

const notificationsSection =
    document.querySelector("#notifications-section");

const notificationsStatus =
    document.querySelector("#notifications-status");

const notificationsList =
    document.querySelector("#notifications-list");

const notificationsReconnectButton =
    document.querySelector("#notifications-reconnect");

const redirectSection =
    document.querySelector("#redirect-section");

const redirectForm =
    document.querySelector("#redirect-form");

const redirectParcelInfo =
    document.querySelector("#redirect-parcel-info");

const redirectLockerSelect =
    document.querySelector("#redirect-locker");

const redirectSubmitButton =
    document.querySelector("#redirect-submit");

const redirectCloseButton =
    document.querySelector("#redirect-close");

const redirectMessage =
    document.querySelector("#redirect-message");

let redirectContext = null;
let redirectLoadController = null;

const redirectAttempts = new Map();
let redirectSubmitting = false;

const parcelsSection = document.querySelector("#parcels-section");
const parcelsMessage = document.querySelector("#parcels-message");
const parcelsList = document.querySelector("#parcels-list");

let parcelsLoading = false;
let parcelsController = null;

const dropOffAttempts = new Map();
const dropOffBusy = new Set();

function dropOffStorageKey(userId, parcelId) {
    return `parcel-locker:drop-off:${userId}:${parcelId}`;
}

function getDropOffAttempt(userId, parcelId) {
    const storageKey = dropOffStorageKey(userId, parcelId);
    let attempt = dropOffAttempts.get(storageKey);

    if (!attempt) {
        try {
            attempt = JSON.parse(sessionStorage.getItem(storageKey));
        } catch {}
    }

    if (!attempt || typeof attempt.key !== "string") {
        attempt = {
            key: crypto.randomUUID(),
            operationId: null
        };
    }

    dropOffAttempts.set(storageKey, attempt);

    try {
        sessionStorage.setItem(storageKey, JSON.stringify(attempt));
    } catch {}

    return attempt;
}

function clearDropOffAttempt(userId, parcelId) {
    const key = dropOffStorageKey(userId, parcelId);
    dropOffAttempts.delete(key);

    try {
        sessionStorage.removeItem(key);
    } catch {}
}

async function startDropOff(parcelId, button, statusLine) {
    if (
        !currentUser ||
        authBusy ||
        submitting ||
        dropOffBusy.has(parcelId)
    ) return;

    const userId = currentUser.id;
    const attempt = getDropOffAttempt(userId, parcelId);

    dropOffBusy.add(parcelId);
    button.disabled = true;
    button.textContent = "Виконується…";
    statusLine.textContent = "Надсилаємо запит на закладення…";

    try {
        let response;

        if (!attempt.operationId) {
            response = await requestJson(
                `/v1/parcels/${encodeURIComponent(parcelId)}/drop-off`,
                {
                    method: "POST",
                    headers: {
                        Accept: "application/json, application/problem+json",
                        "Idempotency-Key": attempt.key
                    }
                }
            );

            if (
                response.status !== 202 ||
                typeof response.data?.id !== "string"
            ) {
                throw new Error("Некоректна відповідь запуску Drop-off.");
            }

            attempt.operationId = response.data.id;

            try {
                sessionStorage.setItem(
                    dropOffStorageKey(userId, parcelId),
                    JSON.stringify(attempt)
                );
            } catch {}
        }

        const path = `/v1/operations/${encodeURIComponent(attempt.operationId)}`;
        const deadline = Date.now() + 60000;

        while (true) {
            const operation =
                response?.data?.id === attempt.operationId
                    ? response.data
                    : (await requestJson(path, {
                        headers: { Accept: "application/json" }
                    })).data;

            response = null;

            if (operation?.id !== attempt.operationId) {
                throw new Error("Неочікуваний ідентифікатор операції.");
            }

            if (operation.status === "succeeded") {
                statusLine.textContent = "Посилку успішно закладено!";
                clearDropOffAttempt(userId, parcelId);
                await loadAllParcels();
                return;
            }

            if (operation.status === "failed") {
                clearDropOffAttempt(userId, parcelId);
                throw new Error(
                    operation.errorCode ||
                    operation.errorMessage ||
                    "Drop-off завершився помилкою."
                );
            }

            if (!["pending", "running"].includes(operation.status)) {
                throw new Error("Невідомий стан операції.");
            }

            statusLine.textContent =
                `Операція ${attempt.operationId}: очікуємо результат…`;

            if (Date.now() >= deadline) {
                throw new Error(
                    "Час очікування минув. Натисніть ще раз, щоб перевірити ту саму операцію."
                );
            }

            await new Promise(resolve => setTimeout(resolve, 2000));
        }
    } catch (error) {
        statusLine.textContent =
            `Не вдалося завершити перевірку: ${error.message}`;

        if (error.status === 401) {
            statusLine.textContent += " Увійдіть знову.";
        }

        button.textContent = "Повторити / перевірити Drop-off";
        button.disabled = false;
    } finally {
        dropOffBusy.delete(parcelId);
    }
}

const pickupSection = document.querySelector("#pickup-operation-section");
const pickupMessage = document.querySelector("#pickup-operation-message");
const stopPickupButton = document.querySelector("#stop-pickup-waiting");

const pickupKeys = new Map();
let pickupController = null;

function pickupStorageKey(userId, parcelId) {
    return `parcel-locker:pickup:${userId}:${parcelId}`;
}

function getPickupKey(userId, parcelId) {
    if (!pickupKeys.has(parcelId)) {
        let saved = null;
        try { saved = sessionStorage.getItem(pickupStorageKey(userId, parcelId)); } catch {}
        const key = saved || crypto.randomUUID();
        pickupKeys.set(parcelId, key);
        try { sessionStorage.setItem(pickupStorageKey(userId, parcelId), key); } catch {}
    }
    return pickupKeys.get(parcelId);
}

function clearPickupKey(userId, parcelId) {
    pickupKeys.delete(parcelId);
    try { sessionStorage.removeItem(pickupStorageKey(userId, parcelId)); } catch {}
}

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

    const pickupUserId = currentUser.id;
    const pickupKey = getPickupKey(pickupUserId, parcelId);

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
                    "Idempotency-Key": pickupKey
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
                clearPickupKey(pickupUserId, parcelId);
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
                clearPickupKey(pickupUserId, parcelId);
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
            `Телефон отримувача: ${parcel.recipientPhone || "не вказано"}\n` +
            `Статус: ${statusLabels[parcel.status] ?? parcel.status}`;

        const expiresAt = Date.parse(parcel.expiresAt);

        if (
            parcel.status === "held" &&
            Number.isFinite(expiresAt) &&
            expiresAt > Date.now()
        ) {
            const redirectButton = document.createElement("button");

            redirectButton.type = "button";
            redirectButton.dataset.redirectParcel = parcel.id;
            redirectButton.textContent = "Переадресувати";

            redirectButton.addEventListener("click", () => {
                openRedirectForm(parcel.id);
            });

            item.append(redirectButton);

            const dropOffButton = document.createElement("button");
            dropOffButton.type = "button";
            dropOffButton.className = "drop-off-button";
            dropOffButton.textContent = "Закласти посилку";
            dropOffButton.disabled = dropOffBusy.has(parcel.id);

            const dropOffStatus = document.createElement("p");
            dropOffStatus.className = "drop-off-status";
            dropOffStatus.setAttribute("role", "status");
            dropOffStatus.setAttribute("aria-live", "polite");

            dropOffButton.addEventListener("click", () => {
                startDropOff(parcel.id, dropOffButton, dropOffStatus);
            });

            item.append(dropOffButton, dropOffStatus);
        }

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
                ? "Час очікування вичерпано. Оновіть сторінку, щоб повторити завантаження."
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

    notificationsSection.hidden = !loggedIn;

    parcelsSection.hidden = !loggedIn;

    if (!loggedIn) {
        clearParcels();
        clearPickupOperation();
        closeRedirectForm();

        clearTimeout(notificationsRetryTimer);
        notificationsRetryTimer = null;
        notificationsRetryDelay = 1000;

        notificationsGeneration++;
        const socket = notificationsSocket;
        notificationsSocket = null;
        socket?.close(1000, "Session ended");

        shownNotificationIds.clear();
        notificationsHistoryPosition = "0";
        notificationsList.replaceChildren();
        notificationsStatus.textContent = "";
    } else if (!authBusy) {
        connectNotifications();
    }


    parcelsList.querySelectorAll("[data-redirect-parcel]")
        .forEach(redirectButton => {
            redirectButton.disabled =
                authBusy || submitting || parcelsLoading ||
                redirectSubmitting;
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

        if (currentUser) {
            loadAllParcels();
        }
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

        if (currentUser) {
            loadAllParcels();
        }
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

        saveReservationAttempt(currentUser.id, null);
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

stopPickupButton.addEventListener("click", () => {
    pickupController?.abort();
});

async function getNotificationsTicket() {
    const { data } = await requestJson("/v1/ws-tickets", {
        method: "POST",
        headers: {
            Accept: "application/json, application/problem+json"
        }
    });

    if (typeof data?.ticket !== "string" || !data.ticket) {
        throw new Error("Сервер не повернув квиток.");
    }

    return data.ticket;
}

let notificationsSocket = null;
let notificationsConnecting = false;
let notificationsGeneration = 0;

const shownNotificationIds = new Set();
let notificationsHistoryPosition = "0";

function displayNotification(notification) {
    if (
        typeof notification?.notificationId !== "string" ||
        typeof notification.type !== "string"
    ) {
        throw new Error("Некоректний формат сповіщення.");
    }

    if (shownNotificationIds.has(notification.notificationId)) {
        return;
    }

    const item = document.createElement("li");

    item.textContent =
        notification.type + "\n" +
        JSON.stringify(notification.payload ?? {}, null, 2);

    notificationsList.prepend(item);
    shownNotificationIds.add(notification.notificationId);
}

async function readNotificationHistory(after = "0") {
    const { data: head } = await requestJson(
        "/v1/me/notifications/head"
    );

    const isPosition = value =>
        typeof value === "string" && /^\d+$/.test(value);

    if (!isPosition(after) || !isPosition(head?.position)) {
        throw new Error("Некоректна позиція історії.");
    }

    if (BigInt(head.position) < BigInt(after)) {
        throw new Error("Межа історії зменшилася.");
    }

    const items = [];
    let cursor = after;

    while (BigInt(cursor) < BigInt(head.position)) {
        const { data: page } = await requestJson(
            `/v1/me/notifications?after=${cursor}` +
            `&through=${head.position}&limit=50`
        );

        if (
            !Array.isArray(page?.items) ||
            !isPosition(page.nextAfter) ||
            typeof page.hasMore !== "boolean"
        ) {
            throw new Error("Некоректна сторінка історії.");
        }

        let lastPosition = BigInt(cursor);

        for (const item of page.items) {
            if (
                !isPosition(item.position) ||
                BigInt(item.position) <= lastPosition ||
                BigInt(item.position) > BigInt(head.position)
            ) {
                throw new Error("Некоректний порядок історії.");
            }

            lastPosition = BigInt(item.position);
        }

        if (
            BigInt(page.nextAfter) !== lastPosition ||
            (page.hasMore && lastPosition === BigInt(cursor))
        ) {
            throw new Error("Історія не просувається.");
        }

        items.push(...page.items);
        cursor = page.hasMore ? page.nextAfter : head.position;
    }

    return { items, position: head.position };
}

let notificationsRetryTimer = null;
let notificationsRetryDelay = 1000;

function scheduleNotificationsReconnect(userId) {
    clearTimeout(notificationsRetryTimer);

    if (currentUser?.id !== userId) {
        return;
    }

    const delay = notificationsRetryDelay;

    notificationsRetryDelay = Math.min(delay * 2, 30000);

    notificationsStatus.textContent =
        `З’єднання втрачено. Повтор через ${delay / 1000} с.`;

    notificationsRetryTimer = setTimeout(() => {
        notificationsRetryTimer = null;

        if (currentUser?.id === userId) {
            connectNotifications();
        }
    }, delay);
}

async function connectNotifications() {
    if (
        !currentUser ||
        authBusy ||
        notificationsConnecting ||
        notificationsReconnectButton.disabled ||
        notificationsSocket?.readyState === WebSocket.CONNECTING ||
        notificationsSocket?.readyState === WebSocket.OPEN
    ) {
        return;
    }

    const userId = currentUser.id;
    const generation = notificationsGeneration;
    notificationsConnecting = true;

    notificationsReconnectButton.disabled = true;
    notificationsStatus.textContent = "Підключаємо сповіщення…";

    try {
        const ticket = await getNotificationsTicket();

        if (currentUser?.id !== userId || notificationsGeneration !== generation) {
            return;
        }

        const url = new URL("/v1/ws", API_BASE_URL);
        url.protocol = url.protocol === "https:" ? "wss:" : "ws:";
        url.searchParams.set("ticket", ticket);

        const previousSocket = notificationsSocket;
        const socket = new WebSocket(url);

        notificationsSocket = socket;
        previousSocket?.close();

        let recoveringHistory = true;
        const bufferedNotifications = [];

        socket.onopen = async () => {
            if (
                notificationsSocket !== socket ||
                currentUser?.id !== userId
            ) {
                return;
            }

            notificationsStatus.textContent = "Завантажуємо історію…";

            try {
                const history = await readNotificationHistory(
                    notificationsHistoryPosition
                );

                if (
                    notificationsSocket !== socket ||
                    currentUser?.id !== userId
                ) {
                    return;
                }

                for (const notification of history.items) {
                    displayNotification(notification);
                }

                for (const notification of bufferedNotifications) {
                    displayNotification(notification);
                }

                notificationsHistoryPosition = history.position;
                bufferedNotifications.length = 0;
                recoveringHistory = false;

                clearTimeout(notificationsRetryTimer);
                notificationsRetryTimer = null;
                notificationsRetryDelay = 1000;

                notificationsStatus.textContent =
                    "Сповіщення підключено. Історію відновлено.";
            } catch (error) {
                if (notificationsSocket !== socket) return;

                notificationsSocket = null;
                socket.close();

                notificationsStatus.textContent =
                    `Не вдалося відновити історію. ${error.message}`;

                if (![401, 403].includes(error.status)) {
                    scheduleNotificationsReconnect(userId);
                }
            }
        };

        socket.onmessage = (event) => {
            if (
                notificationsSocket !== socket ||
                currentUser?.id !== userId
            ) {
                return;
            }

            try {
                const notification = JSON.parse(event.data);

                if (recoveringHistory) {
                    bufferedNotifications.push(notification);
                } else {
                    displayNotification(notification);
                }
            } catch (error) {
                notificationsStatus.textContent =
                    `Не вдалося прочитати сповіщення. ${error.message}`;
            }
        };

        socket.onerror = () => {
            if (notificationsSocket !== socket) return;

            notificationsStatus.textContent =
                "Помилка підключення сповіщень.";
        };

        socket.onclose = (event) => {
            if (notificationsSocket !== socket) return;

            notificationsSocket = null;

            if (event.code === 1008) {
                notificationsStatus.textContent =
                    "Доступ до сповіщень припинено. Увійдіть знову.";
                return;
            }

            scheduleNotificationsReconnect(userId);
        };
    } catch (error) {
        if (currentUser?.id !== userId) return;

        notificationsStatus.textContent = error.message;

        if (![401, 403].includes(error.status)) {
            scheduleNotificationsReconnect(userId);
        }
    } finally {
        notificationsConnecting = false;
        notificationsReconnectButton.disabled = false;
    }
}

notificationsReconnectButton.addEventListener(
    "click",
    connectNotifications
);

function fillRedirectLockers(currentLockerId) {
    redirectLockerSelect.replaceChildren(
        new Option("Оберіть новий поштомат", "")
    );

    for (const locker of lockers) {
        if (locker.id !== currentLockerId) {
            redirectLockerSelect.add(
                new Option(locker.address, locker.id)
            );
        }
    }

    const hasOptions = redirectLockerSelect.options.length > 1;

    redirectLockerSelect.disabled = !hasOptions;
    redirectSubmitButton.disabled = !hasOptions;

    redirectMessage.textContent = hasOptions
        ? ""
        : "Інших поштоматів для переадресації немає.";
}

function getRedirectAttempt(context, targetLockerId) {
    const attemptId = JSON.stringify([
        context.userId,
        context.parcelId
    ]);

    const saved = redirectAttempts.get(attemptId);

    if (saved) {
        if (saved.targetLockerId !== targetLockerId) {
            throw new Error(
                "Спочатку перевірте результат попередньої переадресації."
            );
        }

        return saved;
    }

    const attempt = {
        attemptId,
        parcelId: context.parcelId,
        userId: context.userId,
        targetLockerId,
        etag: context.etag,
        key: crypto.randomUUID(),
        body: JSON.stringify({ targetLockerId })
    };

    redirectAttempts.set(attemptId, attempt);

    return attempt;
}

async function sendRedirectAttempt(attempt, signal) {
    return requestJson(
        `/v1/parcels/${encodeURIComponent(attempt.parcelId)}/redirect`,
        {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                Accept: "application/json, application/problem+json",
                "If-Match": attempt.etag,
                "Idempotency-Key": attempt.key
            },
            body: attempt.body,
            signal
        }
    );
}

async function submitRedirect(event) {
    event.preventDefault();

    if (redirectSubmitting || authBusy || submitting) {
        return;
    }

    const context = redirectContext;

    if (!currentUser || context?.userId !== currentUser.id) {
        redirectMessage.textContent =
            "Відкрийте форму переадресації знову.";
        return;
    }

    if (!redirectForm.reportValidity()) {
        return;
    }

    let attempt;

    try {
        attempt = getRedirectAttempt(
            context,
            redirectLockerSelect.value
        );
    } catch (error) {
        redirectMessage.textContent = error.message;
        return;
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 10000);

    redirectSubmitting = true;
    redirectLockerSelect.disabled = true;
    redirectSubmitButton.disabled = true;
    redirectCloseButton.disabled = true;
    redirectMessage.textContent = "Виконуємо переадресацію…";
    updateAuthUI();

    try {
        const response = await sendRedirectAttempt(
            attempt,
            controller.signal
        );

        if (
            redirectContext !== context ||
            currentUser?.id !== attempt.userId
        ) {
            return;
        }

        if (
            response.status !== 200 ||
            response.data?.id !== attempt.parcelId ||
            response.data.lockerId !== attempt.targetLockerId ||
            typeof response.etag !== "string" ||
            !response.etag.trim()
        ) {
            throw new Error("Неочікувана відповідь переадресації.");
        }

        redirectAttempts.delete(attempt.attemptId);
        redirectContext = null;

        const locker = lockers.find(
            item => item.id === attempt.targetLockerId
        );

        redirectParcelInfo.textContent =
            `Посилка: ${attempt.parcelId}`;

        redirectMessage.textContent =
            "Посилку переадресовано. Новий поштомат: " +
            (locker?.address ?? attempt.targetLockerId);

        clearParcels();
        await loadAllParcels();
    } catch (error) {
        if (
            redirectContext !== context ||
            currentUser?.id !== attempt.userId
        ) {
            return;
        }

        const noAvailableCell =
            error.status === 409 &&
            error.problem?.code === "NO_AVAILABLE_CELL";

        const requestInProgress =
            error.status === 409 &&
            error.problem?.code === "IDEMPOTENCY_IN_PROGRESS";

        const confirmedRejection =
            [400, 401, 403, 404, 412, 422, 428]
                .includes(error.status);

        if (noAvailableCell) {
            redirectAttempts.delete(attempt.attemptId);

            redirectLockerSelect.value = "";
            redirectLockerSelect.disabled = false;

            redirectMessage.textContent =
                "У вибраному поштоматі немає відповідної вільної комірки. " +
                "Оберіть інший поштомат.";
        } else if (confirmedRejection) {
            redirectAttempts.delete(attempt.attemptId);
            redirectContext = null;

            const messages = {
                401: "Сесія завершилася. Увійдіть знову.",
                403: "Переадресація доступна лише відправнику посилки.",
                412: "Посилку вже змінено. Відкрийте форму знову.",
                428: "Сервер вимагає актуальну версію посилки."
            };

            redirectMessage.textContent =
                messages[error.status] ?? error.message;

            if (error.status === 401) {
                currentUser = null;
                currentAttempt = null;
                loginMessage.textContent = messages[401];
            }
        } else if (requestInProgress) {
            redirectMessage.textContent =
                "Попередній запит ще обробляється. " +
                "Повторіть перевірку тією самою кнопкою.";
        } else {
            redirectMessage.textContent =
                "Результат переадресації не підтверджено. " +
                "Повторіть той самий запит. " +
                error.message;
        }
    } finally {
        clearTimeout(timer);
        redirectSubmitting = false;
        redirectCloseButton.disabled = false;

        if (
            redirectContext === context &&
            currentUser?.id === attempt.userId
        ) {
            const hasPendingAttempt =
                redirectAttempts.has(attempt.attemptId);

            redirectLockerSelect.disabled = hasPendingAttempt;
            redirectSubmitButton.disabled = false;

            redirectSubmitButton.textContent = hasPendingAttempt
                ? "Повторити той самий запит"
                : "Переадресувати";
        }

        updateAuthUI();
    }
}

async function openRedirectForm(parcelId) {
    if (!currentUser || authBusy || submitting || redirectSubmitting) {
        return;
    }

    closeRedirectForm();

    const userId = currentUser.id;

    const attemptId = JSON.stringify([userId, parcelId]);
    const saved = redirectAttempts.get(attemptId);

    if (saved) {
        redirectContext = {
            parcelId,
            userId,
            etag: saved.etag
        };

        redirectSection.hidden = false;
        redirectParcelInfo.textContent = `Посилка: ${parcelId}`;

        fillRedirectLockers("");

        const hasTarget = [...redirectLockerSelect.options].some(
            option => option.value === saved.targetLockerId
        );

        if (!hasTarget) {
            redirectLockerSelect.add(
                new Option(saved.targetLockerId, saved.targetLockerId)
            );
        }

        redirectLockerSelect.value = saved.targetLockerId;
        redirectLockerSelect.disabled = true;

        redirectSubmitButton.disabled = false;
        redirectSubmitButton.textContent = "Повторити той самий запит";

        redirectMessage.textContent =
            "Результат попередньої спроби не підтверджено. " +
            "Повтор використає той самий поштомат, ключ і версію посилки.";

        return;
    }

    const controller = new AbortController();
    redirectLoadController = controller;

    const timer = setTimeout(() => controller.abort(), 10000);

    redirectSection.hidden = false;
    redirectMessage.textContent = "Завантажуємо дані посилки…";

    try {
        const { data, etag } = await requestJson(
            `/v1/parcels/${encodeURIComponent(parcelId)}`,
            { signal: controller.signal }
        );

        if (
            redirectLoadController !== controller ||
            currentUser?.id !== userId
        ) {
            return;
        }

        if (
            data?.id !== parcelId ||
            typeof data.lockerId !== "string"
        ) {
            throw new Error("Некоректні дані посилки.");
        }

        if (data.status !== "held") {
            throw new Error(
                "Переадресація доступна лише до закладання посилки."
            );
        }

        const expiresAt = Date.parse(data.expiresAt);

        if (!Number.isFinite(expiresAt)) {
            throw new Error("Некоректний строк бронювання.");
        }

        if (expiresAt <= Date.now()) {
            throw new Error("Строк бронювання вже завершився.");
        }

        if (typeof etag !== "string" || !etag.trim()) {
            throw new Error("Сервер не повернув ETag посилки.");
        }

        redirectContext = {
            parcelId,
            etag,
            userId
        };

        redirectParcelInfo.textContent =
            `Посилка: ${parcelId}\n` +
            `Поточний поштомат: ${data.lockerId}`;

        fillRedirectLockers(data.lockerId);
    } catch (error) {
        if (redirectLoadController !== controller) {
            return;
        }

        redirectMessage.textContent =
            error.name === "AbortError"
                ? "Час завантаження вичерпано. Відкрийте форму знову."
                : error.message;
    } finally {
        clearTimeout(timer);

        if (redirectLoadController === controller) {
            redirectLoadController = null;
        }
    }
}

function closeRedirectForm() {
    if (
        redirectSubmitting &&
        currentUser?.id === redirectContext?.userId
    ) {
        return;
    }

    redirectLoadController?.abort();
    redirectLoadController = null;
    redirectContext = null;

    redirectSection.hidden = true;
    redirectForm.reset();

    redirectParcelInfo.textContent = "";
    redirectMessage.textContent = "";

    redirectLockerSelect.replaceChildren(
        new Option("Оберіть новий поштомат", "")
    );

    redirectLockerSelect.disabled = true;
    redirectSubmitButton.disabled = true;

    redirectSubmitButton.textContent = "Переадресувати";
    redirectCloseButton.disabled = false;
}

redirectCloseButton.addEventListener("click", closeRedirectForm);

redirectForm.addEventListener("submit", submitRedirect);

loadLockers();
checkSession();