const dateFormatter = new Intl.DateTimeFormat("ko-KR", {
  month: "short",
  day: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});
const dated = new Intl.DateTimeFormat("ko-KR", { ...dateFormatter.resolvedOptions(), year: "numeric" });
export const fullTime = (time) => dated.format(new Date(time));
const clockFormatter = new Intl.DateTimeFormat("ko-KR", {
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});
export const fmtTime = (t) => (t ? dateFormatter.format(new Date(t)) : "기록 없음");
export const clock = (t) => (t ? clockFormatter.format(new Date(t)) : "미점검");
export function span(start, end) {
  const s = Math.max(0, Math.floor((Date.parse(end) - Date.parse(start)) / 1000));
  return duration(s);
}

export function duration(seconds) {
  if (!Number.isFinite(seconds) || seconds < 0) return "—";
  const s = Math.round(seconds);
  if (s < 60) return s + "초";
  if (s < 3600) return Math.floor(s / 60) + "분";
  if (s < 86400) return Math.floor(s / 3600) + "시간 " + Math.floor((s % 3600) / 60) + "분";
  return Math.floor(s / 86400) + "일 " + Math.floor((s % 86400) / 3600) + "시간";
}

export function restartLabel(monitor, desk) {
  if (monitor.active || !monitor.pausedUntil) return "";
  if (!desk.targets.includes(monitor.url)) return "주소 설정 필요";
  if (!desk.scheduledChecks) return "자동 점검 꺼짐";
  if (Date.parse(monitor.pausedUntil) <= Date.parse(desk.now)) return "재개 대기 중";
  return fmtTime(monitor.pausedUntil) + " 재개 예정";
}

export function lastMonth(today) {
  const date = new Date(today);
  const ymd = () =>
    [date.getFullYear(), date.getMonth() + 1, date.getDate()]
      .map((n) => String(n).padStart(2, "0"))
      .join("-");
  const to = ymd();
  date.setDate(date.getDate() - 29);
  return { from: ymd(), to };
}
