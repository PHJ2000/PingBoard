import { test } from "node:test";
import assert from "node:assert/strict";
import {
  indexDesk,
  filterRows,
  rate,
  totals,
  incidentCsv,
} from "../../main/resources/static/desk-data.js";
import { duration, restartLabel, span, lastMonth, fullTime } from "../../main/resources/static/desk-time.js";

test("복구 기록이 없으면 숫자 0과 구분하고 평균 초를 반올림한다", () => {
  assert.equal(duration(null), "—");
  assert.equal(duration(0), "0초");
  assert.equal(duration(59.8), "1분");
  assert.equal(duration(3601), "1시간 0분");
  assert.equal(duration(90000), "1일 1시간");
});

const now = "2026-01-01T03:00:00Z";
const service = (id, overrides = {}) => ({
  monitor: {
    id,
    active: true,
    status: "UP",
    url: "a",
    name: "서비스",
    tags: ["Api"],
    environment: "prod",
    lastCheckedAt: now,
    intervalSeconds: 30,
    ...overrides,
  },
  hours: [],
});
const desk = {
  now,
  targets: ["a"],
  services: [
    service(6, { active: false, url: "other", status: "DOWN" }),
    service(2, { lastCheckedAt: "2026-01-01T02:58:45Z" }),
    service(8, { status: "DOWN", lastCheckedAt: null }),
    service(4, { lastCheckedAt: null }),
    service(5, { lastCheckedAt: "2026-01-01T02:58:44.999Z" }),
    service(7, { url: "other", status: "DOWN" }),
    service(3, { environment: "dev", status: "DOWN" }),
  ],
  open: [
    { id: 12, monitorName: '=오류,"A"', environment: "prod", note: "주문 점검", acknowledgedAt: now },
  ],
  recent: [
    { id: 9, monitorName: "과거", environment: "old", outcome: "RECOVERED", acknowledgedAt: now },
  ],
};

test("서버 시각에 맞춘 상태 우선순위와 지연 경계, 원본 순서 보존", () => {
  const board = indexDesk(desk);
  assert.deepEqual(board.environments, ["dev", "old", "prod"]);
  assert.deepEqual(
    desk.services.map(({ monitor }) => board.stateOf(monitor)),
    ["PAUSED", "UP", "DOWN", "UNKNOWN", "LATE", "BLOCKED", "DOWN"],
  );
  const all = board.inEnvironment("");
  assert.deepEqual(
    all.services.map((s) => s.monitor.id),
    [3, 8, 7, 5, 4, 2, 6],
  );
  assert.deepEqual(
    desk.services.map((s) => s.monitor.id),
    [6, 2, 8, 4, 5, 7, 3],
  );
  const later = indexDesk({ ...desk, now: "2026-01-01T03:00:01Z" });
  assert.equal(later.stateOf(desk.services[1].monitor), "LATE");
  assert.equal(board.stateOf(desk.services[1].monitor), "UP");
});

test("필터를 결합해 태그, 장애 번호, 메모와 담당 확인을 찾는다", () => {
  const board = indexDesk(desk);
  const scoped = board.inEnvironment("prod");
  const found = filterRows(scoped, { selection: "DOWN", query: " api " });
  assert.deepEqual(
    found.map((s) => s.monitor.id),
    [8],
  );
  for (const query of ["#12", "주문"]) {
    assert.deepEqual(filterRows(scoped, { issues: true, selection: "ACK", query }), desk.open);
  }
  assert.deepEqual(
    filterRows(board.inEnvironment("old"), { issues: true, selection: "RECOVERED", query: "" }),
    desk.recent,
  );
  assert.deepEqual(filterRows(scoped, { issues: true, selection: "OPEN", query: "" }), []);
});

test("데이터가 없거나 한 건만 실패했을 때 완전 성공과 구분한다", () => {
  assert.equal(rate(totals([])), "—");
  assert.equal(
    rate(
      totals([
        { total: 50000, successes: 49999 },
        { total: 1, successes: 1 },
      ]),
    ),
    "<100%",
  );
  assert.equal(rate({ n: 7, ok: 7 }), "100%");
  assert.equal(rate({ n: 3, ok: 2 }), "66.67%");
});

test("내려받는 장애 파일은 검색 결과만 담고 수식과 따옴표를 처리한다", () => {
  const csv = incidentCsv(desk.open);
  assert.equal(csv.split("\r\n").length, 2);
  assert.ok(csv.includes('"\'=오류,""A"""'));
  assert.ok(csv.includes('"확인 중"'));
  assert.ok(!csv.includes("과거"));
});

test("경과 시간은 서버의 시작·종료 시각으로 계산한다", () => {
  assert.equal(span(now, "2026-01-01T02:59:59Z"), "0초");
  assert.equal(span(now, "2026-01-01T04:59:59Z"), "1시간 59분");
  assert.equal(span(now, "2026-01-02T05:30:00Z"), "1일 2시간");
});

test("timed restarts use server time and expose blocked restarts", () => {
  const scheduled = { ...desk, scheduledChecks: true };
  const m = { active: false, url: "a", pausedUntil: "2026-01-01T03:01:00Z" };
  assert.match(restartLabel(m, scheduled), /재개 예정$/);
  assert.equal(restartLabel(m, { ...scheduled, now: m.pausedUntil }), "재개 대기 중");
  assert.equal(restartLabel(m, desk), "자동 점검 꺼짐");
  assert.equal(restartLabel({ ...m, url: "missing" }, scheduled), "주소 설정 필요");
  assert.equal(restartLabel({ ...m, active: true }, scheduled), "");
  assert.equal(restartLabel({ ...m, pausedUntil: null }, scheduled), "");
});

test("지난 장애 기본 검색은 현지 자정과 연도 경계를 지나도 오늘을 포함한 30일", () => {
  const start = new Date(2026, 0, 1, 0, 1);
  assert.deepEqual(lastMonth(start), { from: "2025-12-03", to: "2026-01-01" });
  assert.equal(start.getFullYear(), 2026);
  assert.deepEqual(lastMonth(new Date(2024, 2, 29, 23, 59)), { from: "2024-02-29", to: "2024-03-29" });
  assert.match(fullTime(start), /2026/);
});
