import { api } from "./desk-api.js";
import { duration, lastMonth } from "./desk-time.js";

export function attachArchive(renderRow, download) {
  const root = document.querySelector("#archive");
  const get = (name) => root.querySelector("#archive-" + name);
  const form = get("form"),
    results = get("results"),
    rows = get("rows");
  const status = get("status"),
    previous = get("prev"),
    next = get("next"),
    csv = get("export");
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  const path = "/api/desk/incidents/archive";
  const format = (text) => zone + " · " + text;
  const range = lastMonth(new Date());
  form.elements.from.value = range.from;
  form.elements.to.value = range.to;
  let version = 0,
    cursors = [],
    nextBefore = null;

  function report(text, bad = false) {
    status.classList.toggle("error", bad);
    status.textContent = format(text);
  }

  function clear() {
    version++;
    cursors = [];
    nextBefore = null;
    rows.replaceChildren();
    results.hidden = csv.hidden = get("summary").hidden = true;
    report("양끝 날짜를 포함합니다. 최근 목록과 별도로 검색합니다.");
    root.removeAttribute("aria-busy");
  }

  function paint({ incidents, summary, nextBefore: more }, pages) {
    get("summary").hidden = !summary;
    if (summary) {
      for (const field of ["total", "recovered", "replaced", "missingNotes"])
        get(field).textContent = summary[field].toLocaleString("ko-KR") + "건";
      const average = get("average");
      average.textContent = duration(summary.recoverySeconds);
      average.title = summary.recoverySeconds == null
        ? "복구 시간 기록 없음"
        : Math.round(summary.recoverySeconds).toLocaleString("ko-KR") + "초";
    }
    rows.replaceChildren(...incidents.map(renderRow));
    cursors = pages;
    nextBefore = more;
    results.hidden = csv.hidden = !incidents.length;
    previous.disabled = pages.length < 2;
    next.disabled = more == null;
    get("pager").hidden = next.disabled && previous.disabled;
    get("number").textContent = pages.length + "페이지";
    if (!incidents.length) {
      report("조건에 맞는 종료 기록이 없습니다.");
      return;
    }
    report("이 페이지에 " + incidents.length + "건 · CSV는 검색 결과 전체, 최대 2,000건");
    results.focus({ preventScroll: true });
    status.scrollIntoView({ block: "nearest" });
  }

  async function search(pages, exporting = false) {
    if (root.hasAttribute("aria-busy") || !form.reportValidity()) return;
    const filter = { ...Object.fromEntries(new FormData(form)), zone, before: pages.at(-1) };
    filter.missingNote = filter.missingNote === "true";
    const ticket = ++version;
    root.setAttribute("aria-busy", "true");
    report(exporting ? "CSV를 준비하는 중입니다." : "검색 중입니다.");
    try {
      const data = await api(path + (exporting ? "?export=true" : ""), "POST", filter);
      if (ticket !== version || !root.open) return;
      if (exporting) {
        if (!data.incidents.length) return report("검색 결과가 바뀌었습니다. 다시 조회하세요.");
        download(data.incidents, "archive-" + filter.from + "-" + filter.to);
        report("검색 결과 " + data.incidents.length + "건을 CSV로 만들었습니다. 시각은 UTC입니다.");
      } else paint(data, pages);
    } catch (e) {
      if (ticket === version) report(e.message, true);
    } finally {
      if (ticket === version) root.removeAttribute("aria-busy");
    }
  }

  form.oninput = clear;
  form.onsubmit = (event) => {
    event.preventDefault();
    search([null]);
  };
  root.ontoggle = () => {
    if (!root.open) clear();
  };
  next.onclick = () => search([...cursors, nextBefore]);
  previous.onclick = () => search(cursors.slice(0, -1));
  csv.onclick = () => search([null], true);

  return {
    clear,
    update(incident) {
      const old = Array.from(rows.children).find((item) => item.dataset.id === String(incident.id));
      if (old || !get("summary").hidden) {
        get("summary").hidden = true;
        old?.replaceWith(renderRow(incident));
        report("메모를 반영했습니다. 검색 결과를 갱신하려면 다시 조회하세요.");
      }
    },
  };
}
