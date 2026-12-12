const feedback = document.querySelector("#message");
const retry = document.querySelector("#retry");
const submit = document.querySelector("form button");
const token = document.querySelector("#csrf");
function show(text, bad = false) {
  feedback.textContent = text;
  feedback.hidden = !text;
  feedback.className = bad ? "notice error" : "notice";
}
async function ready() {
  retry.hidden = true;
  submit.disabled = true;
  show("");
  try {
    const response = await fetch("/auth/csrf", { cache: "no-store", signal: AbortSignal.timeout(8000) });
    if (!response.ok) throw new Error();
    const data = await response.json();
    token.value = data.token;
    token.name = data.name;
    submit.disabled = false;
    const qs = new URLSearchParams(location.search);
    if (qs.has("failed")) show("계정 또는 비밀번호를 다시 확인하세요.", true);
    if (qs.has("logout")) show("로그아웃했습니다.");
    if (qs.has("expired")) show("세션이 만료됐습니다. 다시 로그인하세요.");
  } catch {
    show("서버에 연결할 수 없습니다. 잠시 후 다시 시도하세요.", true);
    retry.hidden = false;
  }
}
retry.addEventListener("click", ready);
window.addEventListener("pageshow", ready);
