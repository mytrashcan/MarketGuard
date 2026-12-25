// api.js 쓰기 요청의 CSRF 재발급·운영자 토큰 입력 흐름 단위 테스트.
import assert from "node:assert/strict";
import test from "node:test";

function json(status, body) {
    return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

/** fetch 호출을 기록하고 경로·헤더에 따라 응답을 돌려주는 가짜 서버. */
function stubServer(handler) {
    const calls = [];
    globalThis.fetch = async (url, options = {}) => {
        const call = { url: String(url), method: options.method || "GET", headers: options.headers || {} };
        calls.push(call);
        return handler(call);
    };
    return calls;
}

/** 운영자 토큰 대화상자를 흉내 낸다: showModal이 호출되면 입력값을 넣고 submit 이벤트를 보낸다. */
function stubOperatorDialog(token) {
    const elements = {};
    for (const id of ["tokenDialog", "tokenForm", "tokenInput", "tokenError", "tokenCancel"]) {
        elements[id] = new EventTarget();
    }
    Object.assign(elements.tokenDialog, { open: false, close() {} });
    Object.assign(elements.tokenInput, { value: "", focus() {} });
    Object.assign(elements.tokenError, { hidden: true, textContent: "" });
    elements.tokenDialog.showModal = () => {
        elements.tokenInput.value = token;
        queueMicrotask(() => elements.tokenForm.dispatchEvent(new Event("submit", { cancelable: true })));
    };
    globalThis.document = { getElementById: id => elements[id] };
}

// 모듈마다 csrfPromise 캐시가 있으므로 테스트마다 쿼리를 붙여 새 인스턴스를 읽는다.
const freshApi = tag => import(`../../main/resources/static/js/api.js?${tag}`);

test("writeApi refreshes an expired CSRF token once after a 403 and retries", async () => {
    let csrfCount = 0;
    const calls = stubServer(call => {
        if (call.url === "/api/csrf") return json(200, { headerName: "X-XSRF-TOKEN", token: `csrf-${++csrfCount}` });
        if (call.headers["X-XSRF-TOKEN"] === "csrf-1") return json(403, { code: "ACCESS_DENIED" });
        return json(200, { ok: true });
    });
    const { writeApi } = await freshApi("csrf-retry");

    const result = await writeApi("/api/cases/1/status", "PATCH", { status: "REVIEWING" });

    assert.deepEqual(result, { ok: true });
    const writes = calls.filter(call => call.url === "/api/cases/1/status");
    assert.equal(writes.length, 2);
    assert.equal(writes[0].headers["X-XSRF-TOKEN"], "csrf-1");
    assert.equal(writes[1].headers["X-XSRF-TOKEN"], "csrf-2");
    assert.equal(calls.filter(call => call.url === "/api/csrf").length, 2);
});

test("writeApi stops after a second 403 instead of retrying forever", async () => {
    let csrfCount = 0;
    const calls = stubServer(call => {
        if (call.url === "/api/csrf") return json(200, { headerName: "X-XSRF-TOKEN", token: `csrf-${++csrfCount}` });
        return json(403, { code: "ACCESS_DENIED" });
    });
    const { writeApi, ApiError } = await freshApi("csrf-persistent");

    await assert.rejects(() => writeApi("/api/cases/1/status", "PATCH", {}),
        error => error instanceof ApiError && error.status === 403);
    assert.equal(calls.filter(call => call.url === "/api/cases/1/status").length, 2);
});

test("writeApi asks for the operator token on a 401 and retries with it", async () => {
    stubOperatorDialog("operator-secret");
    let csrfCount = 0;
    const calls = stubServer(call => {
        if (call.url === "/api/csrf") return json(200, { headerName: "X-XSRF-TOKEN", token: `csrf-${++csrfCount}` });
        if (call.headers["X-Operator-Token"] !== "operator-secret") {
            return json(401, { code: "AUTHENTICATION_REQUIRED" });
        }
        return json(200, { ok: true });
    });
    const { writeApi } = await freshApi("operator-token");

    const result = await writeApi("/api/cases/1/notes", "POST", { note: "확인" });

    assert.deepEqual(result, { ok: true });
    const writes = calls.filter(call => call.url === "/api/cases/1/notes");
    assert.equal(writes.length, 2);
    assert.equal(writes[0].headers["X-Operator-Token"], undefined);
    assert.equal(writes[1].headers["X-Operator-Token"], "operator-secret");
});
