let csrf;

export async function sessionToken() {
  if (!csrf) csrf = await api("/auth/csrf");
  return csrf;
}

export async function api(path, method = "GET", body, extra = {}) {
  const headers = { Accept: "application/json", ...extra };
  if (method !== "GET") {
    if (!csrf) throw Error("연결을 다시 확인하세요.");
    headers[csrf.header] = csrf.token;
  }
  if (body !== undefined) headers["Content-Type"] = "application/json";
  let res;
  try {
    res = await fetch(path, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      cache: "no-store",
      signal: AbortSignal.timeout(22000),
    });
  } catch {
    throw Error("서버 응답을 받지 못했습니다. 새로고침해 처리 결과를 확인하세요.");
  }
  if ([401, 403].includes(res.status) || res.redirected) {
    location.replace("/login.html?expired");
    throw Error("세션이 만료되었습니다.");
  }
  const value = await res.json().catch(() => null);
  if (!res.ok || !value) {
    if (value && ["INVALID_INPUT", "CONFLICT"].includes(value.code)) throw Error(value.message);
    if (res.status === 400) throw Error("입력한 내용과 길이를 확인하세요.");
    if (res.status === 404) throw Error("찾을 수 없는 기록입니다. 화면을 새로고침하세요.");
    throw Error("요청을 완료하지 못했습니다. 새로고침 후 다시 시도하세요.");
  }
  return value;
}
