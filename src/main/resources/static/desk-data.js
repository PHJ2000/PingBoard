export const labels = {
  UP: "정상",
  DOWN: "장애",
  UNKNOWN: "대기",
  PAUSED: "일시정지",
  BLOCKED: "설정 필요",
  LATE: "점검 지연",
};
export const incidentLabels = {
  OPEN: "미확인",
  ACK: "확인 중",
  RECOVERED: "복구",
  REPLACED: "대상 변경",
};

export const issueState = (i) => i.outcome || (i.acknowledgedAt ? "ACK" : "OPEN");

export function totals(hours) {
  return hours.reduce((out, h) => ({ n: out.n + h.total, ok: out.ok + h.successes }), { n: 0, ok: 0 });
}
export function rate({ n, ok }) {
  if (!n) return "—";
  // Never round away a rare failure.
  const percent = (ok * 100) / n;
  if (n !== ok && percent >= 99.995) return "<100%";
  return (ok === n ? "100" : percent.toFixed(2)) + "%";
}

// Build once for each server response. Reuse the same timestamp for every row.
export function indexDesk(desk) {
  const available = new Set(desk.targets);
  const now = Date.parse(desk.now);
  const states = new Map();
  function classify(m) {
    if (!m.active) return "PAUSED";
    if (!available.has(m.url)) return "BLOCKED";
    if (m.status === "DOWN") return "DOWN";
    if (!m.lastCheckedAt) return "UNKNOWN";
    if (now - Date.parse(m.lastCheckedAt) > (m.intervalSeconds * 2 + 15) * 1000) return "LATE";
    return m.status;
  }

  for (const { monitor } of desk.services) states.set(monitor, classify(monitor));
  const stateOf = (monitor) => states.get(monitor) ?? classify(monitor);
  const priority = ["DOWN", "BLOCKED", "LATE", "UNKNOWN", "UP", "PAUSED"];
  const ordered = [...desk.services].sort(
    (a, b) =>
      priority.indexOf(stateOf(a.monitor)) - priority.indexOf(stateOf(b.monitor)) ||
      a.monitor.id - b.monitor.id,
  );
  const all = [...desk.open, ...desk.recent];
  const environments = [
    ...new Set([...desk.services.map((s) => s.monitor.environment), ...all.map((i) => i.environment)]),
  ].sort();

  function inEnvironment(env) {
    const inEnv = (m) => !env || m.environment === env;
    const services = ordered.filter((s) => inEnv(s.monitor));
    const incidents = all.filter(inEnv);

    return { services, incidents, stateOf };
  }

  return { environments, inEnvironment, stateOf };
}

export function filterRows({ services, incidents, stateOf }, { issues, selection, query }) {
  const needle = query.trim().toLocaleLowerCase("ko");
  return issues
    ? incidents.filter(
        (i) =>
          (!selection || selection === issueState(i)) &&
          [i.monitorName, i.environment, i.reason, i.note, "#" + i.id]
            .join(" ")
            .toLowerCase()
            .includes(needle),
      )
    : services.filter(
        ({ monitor: m }) =>
          (!selection || stateOf(m) === selection) &&
          [m.name, m.environment, ...m.tags].join(" ").toLowerCase().includes(needle),
      );
}

export function incidentCsv(filtered) {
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
  return rows.map((row) => row.map(quote).join(",")).join("\r\n");
}
