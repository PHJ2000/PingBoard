const $ = (s) => document.querySelector(s);
const labels = {
  UP: "정상",
  DOWN: "장애",
  UNKNOWN: "대기",
  PAUSED: "일시정지",
  BLOCKED: "설정 필요",
  LATE: "점검 지연",
};
const incidentLabels = { OPEN: "미확인", ACK: "확인 중", RECOVERED: "복구", REPLACED: "대상 변경" };
const modal = $("#modal");
const size = 20;
let panelRevision = 0;
let page = 1,
  desk,
  csrf,
  latest = 0,
  issues = false,
  selection = "",
  query = "",
  env = "",
  busy = 0;
const dateFormatter = new Intl.DateTimeFormat("ko-KR", {
  month: "short",
  day: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});
const clockFormatter = new Intl.DateTimeFormat("ko-KR", {
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});
const fmtTime = (t) => (t ? dateFormatter.format(new Date(t)) : "기록 없음");
const clock = (t) => (t ? clockFormatter.format(new Date(t)) : "미점검");
function span(start, end = desk.now) {
  const s = Math.max(0, Math.floor((Date.parse(end) - Date.parse(start)) / 1000));
  if (s < 60) return s + "초";
  if (s < 3600) return Math.floor(s / 60) + "분";
  if (s < 86400) return Math.floor(s / 3600) + "시간 " + Math.floor((s % 3600) / 60) + "분";
  return Math.floor(s / 86400) + "일 " + Math.floor((s % 86400) / 3600) + "시간";
}
function el(tag, className, ...children) {
  const a = document.createElement(tag);
  if (className) a.className = className;
  a.append(...children.filter((v) => v != null));
  return a;
}
function btn(text, handler, className = "") {
  const b = el("button", className, text);
  b.type = "button";
  b.addEventListener("click", () => run(b, handler));
  return b;
}
function message(text = "", bad = false, inModal = modal.open) {
  const box = inModal ? $("#modal-notice") : $("#notice");
  box.hidden = !text;
  box.className = bad ? "notice error" : "notice";
  box.textContent = text;
  if (bad) box.scrollIntoView({ block: "nearest" });
}
async function run(control, fn) {
  if (control?.disabled) return;
  const panel = modal.open && modal.contains(control) ? $("#content") : null;
  if (panel?.inert) return;
  if (panel) panel.inert = true;
  if (control) {
    control.disabled = true;
    control.setAttribute("aria-busy", "true");
  }
  busy++;
  try {
    await fn();
  } catch (e) {
    message(e.message, true);
  } finally {
    busy--;
    if (panel) panel.inert = false;
    if (control) {
      control.disabled = false;
      control.removeAttribute("aria-busy");
    }
  }
}
async function api(path, method = "GET", body, extra = {}) {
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

function show(title, ...content) {
  panelRevision++;
  $("#content").inert = false;
  message("", false, false);
  message("", false, true);
  $("#dialog-title").textContent = title;
  $("#content").replaceChildren(...content.filter((x) => x != null));
  if (!modal.open) modal.showModal();
  modal.scrollTop = 0;
  $("#close").focus({ preventScroll: true });
}
$("#close").onclick = () => modal.close();
modal.addEventListener("close", () => {
  if (!modal.open) {
    panelRevision++;
    $("#content").replaceChildren();
  }
});

function stateOf(m) {
  if (!m.active) return "PAUSED";
  if (!desk.targets.includes(m.url)) return "BLOCKED";
  if (m.status === "DOWN") return "DOWN";
  if (!m.lastCheckedAt) return "UNKNOWN";
  if (Date.parse(desk.now) - Date.parse(m.lastCheckedAt) > (m.intervalSeconds * 2 + 15) * 1000)
    return "LATE";
  return m.status;
}
const issueState = (i) => i.outcome || (i.acknowledgedAt ? "ACK" : "OPEN");
const badge = (state) =>
  el(
    "span",
    "badge " + state,
    (issues ? incidentLabels[state] : null) || labels[state] || incidentLabels[state],
  );
function totals(hours) {
  return hours.reduce((out, h) => ({ n: out.n + h.total, ok: out.ok + h.successes }), { n: 0, ok: 0 });
}
function rate({ n, ok }) {
  if (!n) return "—";
  // Never round away a rare failure.
  const percent = (ok * 100) / n;
  if (n !== ok && percent >= 99.995) return "<100%";
  return (ok === n ? "100" : percent.toFixed(2)) + "%";
}
function history(hours) {
  const track = el("span", "track");
  const map = new Map(hours.map((h) => [h.hour, h]));
  const { n, ok } = totals(hours);
  track.setAttribute("role", "img");
  track.setAttribute("aria-label", "24시간 성공 " + ok + "건 / 총 " + n + "건");
  for (let i = 0; i < 24; i++) {
    const h = map.get(i);
    const cell = el(
      "span",
      h ? (h.successes === h.total ? "good" : h.successes ? "mixed" : "bad") : "gap",
    );
    cell.title =
      fmtTime(new Date(Date.parse(desk.since) + i * 3600000)) +
      "부터 1시간 · " +
      (h ? h.total + "건 중 성공 " + h.successes + "건" : "점검 없음");
    track.append(cell);
  }
  return track;
}
function serviceRow({ monitor: m, hours }) {
  const row = btn("", () => openService(m.id), "grid row");
  const name = el(
    "span",
    "service",
    el("b", "", m.name),
    el(
      "small",
      "",
      m.environment,
      " · ",
      (m.intervalSeconds % 60 === 0 ? m.intervalSeconds / 60 + "분" : m.intervalSeconds + "초") +
        " 주기",
    ),
  );
  const h = totals(hours);
  const last = el(
    "span",
    "last",
    el("b", "", m.lastLatencyMs == null ? "—" : m.lastLatencyMs + " ms"),
    el(
      "small",
      "",
      m.lastHttpStatus ? "HTTP " + m.lastHttpStatus : m.lastError ? "연결 실패" : "미점검",
    ),
  );
  row.append(
    name,
    badge(stateOf(m)),
    el("span", "chart", history(hours), el("b", "", rate(h))),
    last,
    el(
      "span",
      "checked",
      m.lastCheckedAt ? span(m.lastCheckedAt) + " 전" : "미점검",
      m.lastAlertFailureAt ? el("small", "warn", "알림 실패") : null,
    ),
    el("span", "chev", "›"),
  );
  row.title = m.name + " 상세 보기";
  return row;
}
function issueRow(i) {
  const row = btn("", () => openIncident(i), "grid row");
  row.append(
    el("span", "service", el("b", "", i.monitorName), el("small", "", i.environment + " · #" + i.id)),
    badge(issueState(i)),
    el(
      "span",
      "cause",
      el("b", "", i.reason || "실패 " + i.failures + "회"),
      el("small", "", i.note || "메모 없음"),
    ),
    el("span", "last", fmtTime(i.openedAt)),
    el("span", "checked", span(i.openedAt, i.closedAt || desk.now)),
    el("span", "chev", "›"),
  );
  return row;
}
function options(node, map, first, value) {
  node.replaceChildren(new Option(first, ""), ...Object.entries(map).map(([k, v]) => new Option(v, k)));
  node.value = Object.hasOwn(map, value) ? value : "";
  return node.value;
}
function metric(title, value, type, sub) {
  const card = el("div", "metric " + type, el("span", "metric-label", title), el("b", "", value));
  if (sub) card.append(el("small", "", sub));
  return card;
}
function renderHeader(services, incidents) {
  const sum = $("#summary");
  sum.hidden = false;
  const live = services.filter((s) => s.monitor.active);
  const states = services.map((s) => stateOf(s.monitor));
  const count = (state) => states.filter((v) => v === state).length;
  const open = incidents.filter((i) => !i.closedAt);
  const unseen = open.filter((i) => !i.acknowledgedAt);
  const samples = totals(services.flatMap((s) => s.hours));
  const alert = $("#attention");
  alert.hidden = true;
  if (issues) {
    sum.replaceChildren(
      metric("진행 중", open.length, "DOWN"),
      metric("미확인", unseen.length, "OPEN"),
      metric("확인 중", open.length - unseen.length, "ACK"),
      metric("복구", incidents.filter((i) => i.outcome === "RECOVERED").length, "UP"),
      metric("대상 변경", incidents.filter((i) => i.outcome === "REPLACED").length, "PAUSED"),
    );
  } else {
    sum.replaceChildren(
      metric("모니터", services.length, "ALL"),
      metric("정상", count("UP"), "UP"),
      metric("장애", count("DOWN"), "DOWN"),
      metric("일시정지", count("PAUSED"), "PAUSED"),
      metric(
        "24시간 점검 성공률",
        rate(samples),
        "RATE",
        samples.n
          ? samples.ok.toLocaleString() + " / " + samples.n.toLocaleString() + "건"
          : "수집 대기",
      ),
    );
    const missing = live.length - count("UP") - count("DOWN");
    const alerts = [];
    if (open.length) {
      const paused = new Set(services.filter((s) => !s.monitor.active).map((s) => s.monitor.id));
      const pausedOpen = open.filter((i) => paused.has(i.monitorId)).length;
      const item = el(
        "a",
        "warn-link",
        "미해결 장애 " +
          open.length +
          "건" +
          (pausedOpen ? " (일시정지 " + pausedOpen + "건 포함)" : "") +
          (unseen.length ? " · 미확인 " + unseen.length + "건" : "") +
          " ›",
      );
      item.href = "#incidents";
      alerts.push(item);
    }
    if (missing) alerts.push(el("span", "", "대기·지연·설정 필요 " + missing + "건"));
    if (services.some((x) => x.monitor.lastAlertFailureAt))
      alerts.push(el("span", "", "알림 발송 실패 · 연결 설정 확인"));
    alert.replaceChildren(...alerts);
    alert.hidden = !alerts.length;
  }
  $("#incident-count").hidden = !unseen.length;
  $("#incident-count").textContent = unseen.length;
}

let filtered = [];
function render() {
  if (!desk) return;
  const all = [...desk.open, ...desk.recent];
  const environments = [
    ...new Set([...desk.services.map((s) => s.monitor.environment), ...all.map((i) => i.environment)]),
  ].sort();
  env = options(
    $("#environment"),
    Object.fromEntries(environments.map((v) => [v, v])),
    "모든 환경",
    env,
  );
  const inEnv = (m) => !env || m.environment === env;
  const services = desk.services.filter((s) => inEnv(s.monitor));
  const incidents = all.filter(inEnv);
  renderHeader(services, incidents);
  $("#export").hidden = !issues;
  $("#create").hidden = issues;
  $("#create").disabled = !desk.targets.length;
  $("#board").classList.toggle("events", issues);
  $("#legend").hidden = issues;
  $("#meta").textContent = issues
    ? "최근 30일에 종료된 100건과 진행 중인 장애"
    : "서비스 모니터링 · " +
      new Intl.DateTimeFormat("ko-KR", { month: "long", day: "numeric", weekday: "short" }).format(
        new Date(desk.now),
      );
  $("#labels").replaceChildren(
    ...(issues
      ? ["서비스", "처리 상태", "원인 · 메모", "발생 시각", "경과 시간", ""]
      : ["서비스명", "현재 상태", "24시간 점검 이력", "최근 응답", "마지막 점검", ""]
    ).map((t) => el("span", "", t)),
  );
  const needle = query.trim().toLocaleLowerCase("ko");
  selection = options($("#state"), issues ? incidentLabels : labels, "모든 상태", selection);
  const priority = ["DOWN", "BLOCKED", "LATE", "UNKNOWN", "UP", "PAUSED"];
  filtered = issues
    ? incidents.filter(
        (i) =>
          (!selection || selection === issueState(i)) &&
          [i.monitorName, i.environment, i.reason, i.note, "#" + i.id]
            .join(" ")
            .toLowerCase()
            .includes(needle),
      )
    : services
        .filter(
          ({ monitor: m }) =>
            (!selection || stateOf(m) === selection) &&
            [m.name, m.environment, ...m.tags].join(" ").toLowerCase().includes(needle),
        )
        .sort(
          (a, b) =>
            priority.indexOf(stateOf(a.monitor)) - priority.indexOf(stateOf(b.monitor)) ||
            a.monitor.id - b.monitor.id,
        );
  $("#list-title").replaceChildren(
    issues ? "장애 목록" : "서비스 목록",
    el("span", "total", String(filtered.length)),
  );
  $("#export").disabled = !filtered.length;
  const pages = Math.ceil(filtered.length / size);
  page = Math.max(1, Math.min(pages, page));
  $("#rows").replaceChildren(
    ...filtered.slice(size * (page - 1), size * page).map(issues ? issueRow : serviceRow),
  );
  if (!filtered.length) {
    const empty = el("div", "empty");
    if (env || selection || query) {
      empty.append(
        el("h3", "", "조건에 맞는 기록이 없습니다."),
        btn("검색과 필터 해제", () => {
          env = "";
          reset();
        }),
      );
    } else if (issues) {
      empty.append(
        el("h3", "", "기록된 장애가 없습니다."),
        el("p", "", "실패가 발생하면 여기에서 담당 확인과 메모를 남길 수 있습니다."),
      );
    } else {
      empty.append(el("img", ""), el("h3", "", "첫 서비스를 등록하세요"));
      empty.firstChild.src = "/logo.svg";
      empty.firstChild.alt = "";
      if (desk.targets.length) {
        empty.append(
          el("p", "", "이름과 점검 주기를 설정하면 상태와 응답 시간을 기록합니다."),
          btn("점검 시작하기", () => editor(), "primary"),
        );
      } else
        empty.append(el("p", "", "PINGBOARD_TARGETS에 점검할 주소를 추가하고 서버를 재시작하세요."));
    }
    $("#rows").append(empty);
  }
  $("#pager").hidden = pages <= 1;
  const previous = btn("이전", () => {
    page--;
    render();
  });
  previous.disabled = page === 1;
  const next = btn("다음", () => {
    page++;
    render();
  });
  next.disabled = page === pages;
  $("#pager").replaceChildren(previous, el("span", "", page + " / " + pages), next);
  $("#detail").textContent =
    "시간대 " +
    Intl.DateTimeFormat().resolvedOptions().timeZone +
    " · " +
    (desk.alertsEnabled ? "연속 " + desk.threshold + "회 실패 시 알림" : "외부 알림 꺼짐");
}
function reset() {
  query = "";
  selection = "";
  page = 1;
  $("#search").value = "";
  render();
}
function route() {
  panelRevision++;
  if (modal.open) modal.close();
  issues = location.hash === "#incidents";
  const title = issues ? "장애 기록" : "서비스 현황";
  document.title = title + " · PingBoard";
  $("#title").textContent = title;
  for (const tab of document.querySelectorAll("nav a")) {
    if (tab.id === (issues ? "incidents-tab" : "overview-tab")) tab.setAttribute("aria-current", "page");
    else tab.removeAttribute("aria-current");
  }
  $("#search").placeholder = issues ? "서비스명, 원인, 메모" : "서비스명 또는 태그";
  message();
  reset();
}
function field(label, value) {
  return el("div", "fact", el("dt", "", label), el("dd", "", value));
}
function tagFor(url) {
  try {
    return new URL(url).hostname;
  } catch {
    return "";
  }
}
function editor(current = null) {
  const edit = Boolean(current);
  show(edit ? "서비스 설정" : "서비스 등록", $("#editor").content.cloneNode(true));
  const form = $("#monitor-form"),
    fields = form.elements;
  for (const url of desk.targets) fields.url.add(new Option(url, url));
  if (edit) {
    for (const name of ["name", "url", "intervalSeconds", "environment"])
      fields[name].value = current[name];
    fields.tags.value = current.tags.join(", ");
    form.querySelector("button").textContent = "변경 사항 저장";
    const warning = el(
      "p",
      "notice",
      "주소를 바꾸면 기존 장애를 대상 변경으로 종료하고 새 주소의 이력을 따로 집계합니다.",
    );
    form.querySelector("button").before(warning);
    const check = () => (warning.hidden = fields.url.value === current.url);
    fields.url.addEventListener("change", check);
    check();
  } else {
    fields.name.placeholder =
      tagFor(fields.url.value) === "127.0.0.1" ? "예) PingBoard 자체 점검" : "예) 결제 서비스";
  }
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    run(event.submitter || form.querySelector("button"), async () => {
      const item = Object.fromEntries(new FormData(form));
      item.name = item.name.trim();
      item.environment = item.environment.trim();
      item.tags = item.tags
        .split(",")
        .map((v) => v.trim())
        .filter(Boolean);
      item.intervalSeconds = Number(item.intervalSeconds);
      if (!item.name || !item.environment) throw Error("서비스 이름과 환경을 입력하세요.");
      if (item.tags.length > 20 || item.tags.some((t) => t.length > 50))
        throw Error("태그는 50자 이내로 20개까지 입력하세요.");
      const result = await api(
        "/api/monitors" + (edit ? "/" + current.id : ""),
        edit ? "PATCH" : "POST",
        item,
        edit ? { "X-Configuration-Revision": String(current.configurationChangedAt) } : {},
      );
      modal.close();
      env = "";
      reset();
      await load();
      message(
        result.name + (edit ? " 설정을 저장했습니다." : " 등록 완료 · 다음 점검부터 결과가 표시됩니다."),
      );
    });
  });
  fields.name.focus();
}
async function openService(id) {
  const revision = ++panelRevision;
  const record = desk.services.find((s) => s.monitor.id === id);
  if (!record) throw Error("서비스를 찾을 수 없습니다.");
  const m = record.monitor;
  const checks = await api("/api/monitors/" + id + "/checks");
  if (revision !== panelRevision) return;
  const configured = desk.targets.includes(m.url);
  const detail = el(
    "dl",
    "facts",
    field("점검 주소", configured ? m.url : "등록되지 않은 주소"),
    field("환경", m.environment + " · " + m.intervalSeconds + "초"),
    field("태그", m.tags.join(" · ") || "없음"),
    field("마지막 성공", fmtTime(m.lastSuccessCheckedAt)),
    field("연속 실패", m.consecutiveFailures + "회"),
  );
  if (m.lastAlertFailureAt) detail.append(field("최근 알림 실패", fmtTime(m.lastAlertFailureAt)));
  const list = el("div", "checks");
  list.tabIndex = 0;
  list.setAttribute("role", "region");
  list.setAttribute("aria-label", "최근 점검 기록");
  for (const c of checks) {
    const item = el(
      "div",
      "check",
      el("time", "", fmtTime(c.checkedAt)),
      badge(c.status),
      el("span", "", c.httpStatus ? "HTTP " + c.httpStatus : c.errorMessage || "연결 실패"),
      el("b", "", c.latencyMs == null ? "—" : c.latencyMs + " ms"),
    );
    item.title = clock(c.checkedAt);
    list.append(item);
  }
  if (!checks.length) list.append(el("p", "hint", "아직 점검 기록이 없습니다."));
  const change = async (action) => {
    await api("/api/monitors/" + id + "/" + action, "POST");
    await load();
    if (!modal.open || panelRevision !== opened) return;
    if (action === "checks") await openService(id);
    else {
      modal.close();
      message(m.name + (action === "pause" ? " 점검을 일시정지했습니다." : " 점검을 재개했습니다."));
    }
  };
  const pause = btn(m.active ? "일시정지" : "점검 재개", () => change(m.active ? "pause" : "resume"));
  const edit = btn("설정 변경", () => editor(m));
  const runNow = btn("지금 점검", () => change("checks"), "primary");
  runNow.disabled = !configured || !m.active;
  pause.disabled = !configured && !m.active;
  edit.disabled = !desk.targets.length;
  const action = el("div", "actions", runNow, pause, edit);
  const head = el(
    "div",
    "inline",
    badge(stateOf(m)),
    el("span", "", rate(totals(record.hours)) + " · 24시간 점검 성공률"),
  );
  const open = desk.open.find((i) => i.monitorId === m.id);
  show(
    m.name,
    head,
    history(record.hours),
    action,
    configured
      ? null
      : el("p", "notice", "운영 설정에서 점검 주소를 확인하세요. 현재 자동 점검이 중지됐습니다."),
    open ? btn("진행 중인 장애 보기", () => openIncident(open)) : null,
    detail,
    el("h3", "", "최근 점검 " + checks.length + "건"),
    list,
  );
  const opened = panelRevision;
}

// Page independently from the handoff form so an unsaved note stays intact.
function incidentEvidence(incident) {
  const section = el("section", "evidence");
  section.setAttribute("aria-label", "장애 점검 이력");
  const loadPage = async (after, previous) => {
    const page = await api("/api/desk/incidents/" + incident.id + "/checks?after=" + after);
    if (!section.isConnected || !modal.open) return;
    const start = previous.at(-1)?.end ?? 0;
    const end = start + page.checks.length;
    const heading = el("h3", "", page.checks.length
      ? "점검 " + (start + 1) + "–" + end + "번째" : "점검 기록 없음");
    heading.tabIndex = -1;
    const current = page.outcome ? incidentLabels[page.outcome] : "진행 중";
    const recovery = page.recovery;
    const info = el("small", "", current +
      (recovery ? " HTTP " + recovery.httpStatus + " · " + recovery.latencyMs + " ms" : "") +
      " · 실패 " + page.failures + "회 · 발생 순서");
    const list = el("div", "checks");
    list.tabIndex = 0;
    list.setAttribute("role", "region");
    list.setAttribute("aria-label", "해당 장애의 점검 응답");
    for (const check of page.checks) {
      const at = el("time", "", fmtTime(check.checkedAt) + ":" + clock(check.checkedAt).slice(-2));
      at.dateTime = check.checkedAt;
      at.title = check.checkedAt;
      list.append(el("div", "check",
        at,
        el("span", "badge " + check.status, check.status === "UP" ? "복구" : "실패"),
        el("span", "", check.httpStatus ? "HTTP " + check.httpStatus : check.errorMessage || "연결 실패"),
        el("b", "", check.latencyMs == null ? "—" : check.latencyMs + " ms"),
      ));
    }
    const actions = el("div", "actions");
    if (previous.length)
      actions.append(btn("이전 기록", () => loadPage(previous.at(-1).after, previous.slice(0, -1))));
    if (page.nextAfter != null)
      actions.append(btn("다음 기록", () => loadPage(page.nextAfter, [...previous, { after, end }])));
    actions.append(btn("이력 갱신", () => loadPage(after, previous)));
    section.replaceChildren(heading, info, list, actions);
    if (page.outcome !== incident.outcome || page.failures !== incident.failures) {
      section.append(el("p", "hint", "장애 상태가 바뀌었습니다. 메모를 저장한 뒤 목록을 새로고침하세요."));
    }
    requestAnimationFrame(() => {
      if (heading.isConnected && modal.open) {
        heading.focus({ preventScroll: true });
        section.scrollIntoView({ block: "nearest" });
      }
    });
  };
  section.append(btn("점검 이력 보기", () => loadPage(0, [])));
  return section;
}

function openIncident(i) {
  const meta = el(
    "dl",
    "facts",
    field("발생", fmtTime(i.openedAt)),
    field("종료", i.closedAt ? fmtTime(i.closedAt) : "진행 중"),
    field("경과 시간", span(i.openedAt, i.closedAt || desk.now)),
    field("실패", i.failures + "회 · " + (i.reason || "응답 없음")),
    field(
      "담당 확인",
      i.acknowledgedAt ? i.acknowledgedBy + " · " + fmtTime(i.acknowledgedAt) : "미확인",
    ),
  );
  const note = el("textarea", "");
  note.rows = 4;
  note.value = i.note || "";
  note.maxLength = 1500;
  const write = async (method, path, body) => {
    const revision = panelRevision;
    const updated = await api("/api/desk/incidents/" + i.id + path, method, body);
    await load();
    if (!modal.open || panelRevision !== revision) return;
    openIncident(updated);
    message(method === "PUT" ? "인수인계 메모를 저장했습니다." : "장애를 확인 중으로 표시했습니다.");
  };
  const ack =
    !i.closedAt && !i.acknowledgedAt ? btn("장애 확인 시작", () => write("POST", "/acknowledge")) : null;
  if (ack)
    note.addEventListener("input", () => {
      ack.disabled = note.value !== (i.note || "");
    });
  const save = btn(
    "메모 저장",
    () => {
      if (!note.value.trim()) throw Error("메모를 작성하세요.");
      return write("PUT", "/note", { text: note.value.trim(), expectedTime: i.notedAt });
    },
    "primary",
  );
  const link = btn("서비스 상세", () => openService(i.monitorId));
  show(
    i.monitorName + " · #" + i.id,
    el("div", "inline", badge(issueState(i)), el("span", "", i.environment), link),
    meta,
    ack,
    incidentEvidence(i),
    el("label", "", "인수인계 메모", note),
    el(
      "small",
      "",
      i.notedBy ? i.notedBy + " · " + fmtTime(i.notedAt) : "민감한 정보나 인증 정보는 입력하지 마세요.",
    ),
    save,
  );
}
function exportCsv() {
  const quote = (cell) => {
    const text = String(cell ?? "");
    const safe = /^[\s\u0000-\u001f]*[=+@-]/.test(text) ? "'" + text : text;
    return '"' + safe.replaceAll('"', '""') + '"';
  };
  const rows = [
    [
      "번호",
      "서비스",
      "환경",
      "상태",
      "발생 시각(UTC)",
      "종료 시각(UTC)",
      "실패 수",
      "최근 오류",
      "담당 확인",
      "메모",
    ],
    ...filtered.map((i) => [
      i.id,
      i.monitorName,
      i.environment,
      incidentLabels[issueState(i)],
      i.openedAt,
      i.closedAt,
      i.failures,
      i.reason,
      i.acknowledgedBy,
      i.note,
    ]),
  ];
  const csv = rows.map((row) => row.map(quote).join(",")).join("\r\n");
  const link = el("a", "");
  link.href = URL.createObjectURL(new Blob(["\ufeff", csv], { type: "text/csv;charset=UTF-8" }));
  link.download = "pingboard-" + desk.now.slice(0, 10) + ".csv";
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 5000);
}
async function load() {
  const sequence = ++latest;
  try {
    if (!csrf) {
      csrf = await api("/auth/csrf");
      $("#logout-token").value = csrf.token;
      $("#logout-token").name = csrf.name;
      $("#logout").disabled = false;
    }
    const data = await api("/api/desk");
    if (sequence !== latest) return;
    desk = data;
    $("#sync").textContent = clock(desk.now) + " 갱신";
    $("#sync").classList.remove("lost");
    message("", false, false);
    render();
  } catch (error) {
    if (sequence !== latest) return;
    $("#sync").classList.add("lost");
    $("#sync").textContent = "연결 끊김";
    if (!desk) $("#rows").replaceChildren(el("p", "empty", "연결을 확인하고 새로고침하세요."));
    throw error;
  }
}
$("#refresh").onclick = (e) => run(e.currentTarget, load);
$("#create").onclick = () => editor();
$("#search").oninput = (e) => {
  query = e.target.value;
  page = 1;
  render();
};
$("#state").onchange = (e) => {
  selection = e.target.value;
  page = 1;
  render();
};
$("#environment").onchange = (e) => {
  env = e.target.value;
  page = 1;
  render();
};
$("#export").onclick = exportCsv;
window.addEventListener("hashchange", route);
window.addEventListener("pageshow", (e) => {
  if (e.persisted) location.reload();
});
function refreshVisible() {
  if (
    document.hidden ||
    modal.open ||
    !$("#automatic").checked ||
    busy ||
    $("#rows").contains(document.activeElement)
  )
    return;
  run(null, load);
}
document.addEventListener("visibilitychange", refreshVisible);
setInterval(refreshVisible, 15000);
route();
run(null, load);
