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
export const fmtTime = (t) => (t ? dateFormatter.format(new Date(t)) : "기록 없음");
export const clock = (t) => (t ? clockFormatter.format(new Date(t)) : "미점검");
export function span(start, end) {
  const s = Math.max(0, Math.floor((Date.parse(end) - Date.parse(start)) / 1000));
  if (s < 60) return s + "초";
  if (s < 3600) return Math.floor(s / 60) + "분";
  if (s < 86400) return Math.floor(s / 3600) + "시간 " + Math.floor((s % 3600) / 60) + "분";
  return Math.floor(s / 86400) + "일 " + Math.floor((s % 86400) / 3600) + "시간";
}
