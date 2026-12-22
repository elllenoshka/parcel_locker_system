export function validateParcelList(data) {
    if (!Array.isArray(data?.items)) {
        throw new Error("Відсутній масив items.");
    }

    if (
        data.nextCursor !== null &&
        (
            typeof data.nextCursor !== "string" ||
            data.nextCursor.length === 0
        )
    ) {
        throw new Error("nextCursor має бути непорожнім рядком або null.");
    }

    data.items.forEach((parcel, index) => {
        if (!parcel || typeof parcel !== "object") {
            throw new Error(`items[${index}]: некоректна посилка.`);
        }

        for (const field of [
            "id", "lockerId", "cellId", "size", "status"
        ]) {
            if (typeof parcel[field] !== "string") {
                throw new Error(
                    `items[${index}].${field} має бути рядком.`
                );
            }
        }

        if (!Number.isInteger(parcel.weightG)) {
            throw new Error(
                `items[${index}].weightG має бути цілим числом.`
            );
        }
    });
}

export function validateCurrentUser(data) {
    for (const field of ["id", "login", "name"]) {
        if (typeof data?.[field] !== "string") {
            throw new Error(`${field} має бути рядком.`);
        }
    }

    if (!["user", "staff"].includes(data.role)) {
        throw new Error("Непідтримувана роль користувача.");
    }
}

export function validateLockerList(data) {
    if (!Array.isArray(data?.items)) {
        throw new Error("Відсутній масив поштоматів items.");
    }

    data.items.forEach((locker, index) => {
        if (
            !locker ||
            typeof locker.id !== "string" ||
            typeof locker.address !== "string"
        ) {
            throw new Error(
                `items[${index}]: потрібні рядки id та address.`
            );
        }

        if (locker.tz) {
            try {
                new Intl.DateTimeFormat("uk-UA", {
                    timeZone: locker.tz
                }).format(new Date());
            } catch {
                throw new Error(
                    `items[${index}]: некоректна часова зона tz.`
                );
            }
        }
    });
}

function isNotificationPosition(value) {
    return typeof value === "string" && /^\d+$/.test(value);
}

export function validateNotificationHead(data) {
    if (!isNotificationPosition(data?.position)) {
        throw new Error("position має бути рядком із цифрами.");
    }
}

export function validateNotificationList(data) {
    if (!Array.isArray(data?.items)) {
        throw new Error("Відсутній масив сповіщень items.");
    }

    if (
        !isNotificationPosition(data.nextAfter) ||
        typeof data.hasMore !== "boolean"
    ) {
        throw new Error("Некоректні nextAfter або hasMore.");
    }

    let previousPosition = 0n;
    const ids = new Set();

    for (const item of data.items) {
        if (
            typeof item?.notificationId !== "string" ||
            item.notificationId.length === 0 ||
            typeof item.type !== "string" ||
            !isNotificationPosition(item.position)
        ) {
            throw new Error("Некоректний формат сповіщення.");
        }

        const position = BigInt(item.position);

        if (position <= previousPosition) {
            throw new Error("Позиції сповіщень мають зростати.");
        }

        if (ids.has(item.notificationId)) {
            throw new Error("Повторний notificationId у сторінці.");
        }

        previousPosition = position;
        ids.add(item.notificationId);
    }

    if (BigInt(data.nextAfter) !== previousPosition) {
        throw new Error("nextAfter не відповідає останній позиції.");
    }

    if (data.hasMore && data.items.length === 0) {
        throw new Error("Порожня сторінка не просуває історію.");
    }
}

export async function checkClientV1Compatibility(
    apiBase = "http://localhost:8080"
) {
    const fixtureResponse = await fetch(
        new URL("./client-v1-requests.json", import.meta.url),
        { cache: "no-store" }
    );

    if (!fixtureResponse.ok) {
        throw new Error("Не вдалося завантажити збережені запити.");
    }

    const fixture = await fixtureResponse.json();

    if (!Array.isArray(fixture.requests) || !fixture.requests.length) {
        throw new Error("Список збережених запитів порожній.");
    }

    const validators = new Map([
        ["parcel-list-v1", validateParcelList],
        ["current-user-v1", validateCurrentUser],
        ["locker-list-v1", validateLockerList],
        ["notification-head-v1", validateNotificationHead],
        ["notification-list-v1", validateNotificationList]
    ]);

    const results = [];

    for (const request of fixture.requests) {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 10000);

        try {
            const validate = validators.get(request.responseContract);
            if (
                request.method !== "GET" ||
                !request.path?.startsWith("/v1/") ||
                typeof validate !== "function"
            ) {
                throw new Error("Непідтримуваний збережений запит.");
            }

            const response = await fetch(
                new URL(request.path, apiBase),
                {
                    method: request.method,
                    credentials: "include",
                    cache: "no-store",
                    headers: { Accept: "application/json" },
                    signal: controller.signal
                }
            );

            if (response.status !== request.expectedStatus) {
                throw new Error(
                    `Очікується HTTP ${request.expectedStatus}, ` +
                    `отримано ${response.status}.`
                );
            }

            validate(await response.json());

            results.push({
                request: request.name,
                result: "PASS",
                detail: "Відповідь відповідає контракту клієнта v1."
            });
        } catch (error) {
            results.push({
                request: request.name,
                result: "FAIL",
                detail: error.message
            });
        } finally {
            clearTimeout(timer);
        }
    }

    console.table(results);

    if (results.some(item => item.result === "FAIL")) {
        throw new Error("Перевірка сумісності не пройдена.");
    }

    return results;
}