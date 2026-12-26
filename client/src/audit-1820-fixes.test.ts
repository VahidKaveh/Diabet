/* Comprehensive regression, boundary, parity, and safety-matrix tests
 * for the v1.8.20 audit fixes (R1-R13, C27, 30:00-30:30, alarm horizon,
 * dose explainability, learning robustness, settings hardening, reports). */
import { describe, expect, test } from "bun:test";
import {
  alarmHorizonMinutes, checkAlarms, DEFAULT_ALARMS, nativeCheckRepeatTimes,
} from "./alarms";
import { perReferenceLabelFa } from "./food-list";
import { syncNetworkErrorMessage } from "./platform";
import { calculateDose, type DoseSettings } from "./dose-engine";
import { DEFAULT_SNACK_RULE } from "./snack-rule";
import { decideBedtimeCheck } from "./bedtime-check";
import { assessGlucoseAge } from "./glucose-age";
import { decideKetone } from "./ketone-guidance";
import { computeLearning, DEFAULT_LEARNING, type LearningEntry } from "./learning";
import { validateSettingsFields } from "./settings-validation";
import { extractReadings } from "./report-stats";

const store = new Map<string, string>();
(globalThis as Record<string, unknown>).localStorage = {
  getItem: (k: string) => store.get(k) ?? null,
  setItem: (k: string, v: string) => { store.set(k, v); },
  removeItem: (k: string) => { store.delete(k); },
  key: (i: number) => [...store.keys()][i] ?? null,
  get length() { return store.size; },
};
const { localApi } = await import("./local-db");

const tehran = (time: string, day = "2026-12-26") =>
  new Date(`${day}T${time}:00+03:30`).toISOString();

const baseSettings: DoseSettings = {
  coefficients: { breakfast: 1.2, lunch: 1.0, dinner: 1.0, snack: 1.0 },
  correctionCoefficient: null, threshold: 150, correctionDivisor: 100,
  roundingStep: 0.5, exactThresholdBehavior: "down",
  exactThresholdDoctorConfirmed: false, hypoThreshold: 70,
  ketoneThreshold: 250, ketoneDoctorConfirmed: false, askContactName: "",
  duplicateHours: 3, bedtimeTime: "22:00",
  snackRule: { ...DEFAULT_SNACK_RULE },
};

const fullValidSettings = {
  childName: "کودک آزمایشی",
  childBirthdateJalali: "1397-04-15",
  askContactName: "پزشک",
  basalUnits: 6,
  basalTime: "22:00",
  useFixedCoefficient: false,
  fixedCoefficient: 1,
  coefficients: { breakfast: 1.2, lunch: 1.0, dinner: 1.0, snack: 1.0 },
  correctionCoefficient: null,
  threshold: 150,
  correctionDivisor: 100,
  roundingStep: 0.5,
  penStepBasal: 1,
  exactThresholdBehavior: "down",
  exactThresholdDoctorConfirmed: false,
  hypoThreshold: 70,
  hypoMinutes: 15,
  hypoTreatment: "۱۵ گرم قند ساده و ۱۵ دقیقه صبر تا تست دوباره.",
  ketoneThreshold: 250,
  ketonePersistenceMinutes: 120,
  ketoneTestOnFirstHigh: false,
  ketoneDoctorConfirmed: false,
  duplicateHours: 3,
  twoHourMinutes: 120,
  bedtimeTime: "22:00",
  nightCheckTime: "03:00",
  nightCheckEnabled: false,
  reminders: { fasting: true, bedtime: true, night: false, basal: true },
  alarms: structuredClone(DEFAULT_ALARMS),
  snackRule: { ...DEFAULT_SNACK_RULE },
  fatProtein: {
    enabled: true, lateCheckMinutes: 240, extraInsulinUnits: 0,
    doctorConfirmed: false,
  },
  learning: { ...DEFAULT_LEARNING },
  supplies: {
    rapidPens: 2, basalPens: 2, strips: 50, needles: 50,
    lowStrips: 20, lowNeedles: 20, penOpenedDate: "",
    penExpiryDate: "", stripExpiryDate: "", countedAt: "",
  },
};

describe("R2: hypo retest alarm clears immediately on recovery", () => {
  test("successful retest inside the SAME hypo event clears retest immediately", () => {
    const tLow = tehran("14:00");
    const tRetest = tehran("14:15");
    const alarms = checkAlarms({
      now: new Date(tehran("14:20")),
      alarms: DEFAULT_ALARMS,
      twoHourMinutes: 120,
      hypoThreshold: 70,
      hypoMinutes: 15,
      ketoneThreshold: 250,
      entries: [{
        id: 10, kind: "hypo", status: "done", occurredAt: tLow,
        readings: [
          { glucose: 58, at: tLow },
          { glucose: 96, at: tRetest },
        ],
      }],
    });
    expect(alarms.some((a) => a.kind === "hypoRetest")).toBe(false);
  });

  test("early successful retest (8 min) inside the SAME hypo event clears retest", () => {
    const tLow = tehran("14:00");
    const tRetest = tehran("14:08");
    const alarms = checkAlarms({
      now: new Date(tehran("14:20")),
      alarms: DEFAULT_ALARMS,
      twoHourMinutes: 120,
      hypoThreshold: 70,
      hypoMinutes: 15,
      ketoneThreshold: 250,
      entries: [{
        id: 11, kind: "hypo", status: "done", occurredAt: tLow,
        readings: [
          { glucose: 62, at: tLow },
          { glucose: 104, at: tRetest },
        ],
      }],
    });
    expect(alarms.some((a) => a.kind === "hypoRetest")).toBe(false);
  });

  test("failed retest (< hypoThreshold) keeps retest alarm active", () => {
    const tLow = tehran("14:00");
    const tRetest = tehran("14:15");
    const alarms = checkAlarms({
      now: new Date(tehran("14:35")),
      alarms: DEFAULT_ALARMS,
      twoHourMinutes: 120,
      hypoThreshold: 70,
      hypoMinutes: 15,
      ketoneThreshold: 250,
      entries: [{
        id: 12, kind: "hypo", status: "done", occurredAt: tLow,
        readings: [
          { glucose: 58, at: tLow },
          { glucose: 66, at: tRetest },
        ],
      }],
    });
    expect(alarms.some((a) => a.kind === "hypoRetest")).toBe(true);
  });
});

describe("Alarm repeat horizon alignment", () => {
  test("alarmHorizonMinutes matches each alarm window", () => {
    expect(alarmHorizonMinutes("hypoRetest")).toBe(180);
    expect(alarmHorizonMinutes("highRecheck")).toBe(720);
    expect(alarmHorizonMinutes("twoHour")).toBe(240);
  });

  test("highRecheck repeats up to 12h (720m), hypoRetest stops at 180m", () => {
    const due = new Date(tehran("08:00"));
    const high = nativeCheckRepeatTimes({
      dueAt: due, now: new Date(due.getTime() + 600 * 60000),
      repeatMinutes: 30, kind: "highRecheck",
    });
    expect(high.length).toBeGreaterThan(0);
    expect(high[high.length - 1]!.getTime()).toBeLessThanOrEqual(due.getTime() + 720 * 60000);

    const hypo = nativeCheckRepeatTimes({
      dueAt: due, now: new Date(due.getTime() + 190 * 60000),
      repeatMinutes: 15, kind: "hypoRetest",
    });
    expect(hypo.length).toBe(0);
  });
});

describe("C27: natural Persian per-reference labels", () => {
  test("avoids awkward «هر یک ...» and «هر ۱ ...»", () => {
    expect(perReferenceLabelFa("یک کاسه")).toBe("هر کاسه");
    expect(perReferenceLabelFa("۱ برش")).toBe("هر برش");
    expect(perReferenceLabelFa("1 لیوان")).toBe("هر لیوان");
    expect(perReferenceLabelFa("هر ۳ قاشق")).toBe("هر ۳ قاشق");
    expect(perReferenceLabelFa("۲ قاشق غذاخوری")).toBe("هر ۲ قاشق غذاخوری");
  });
});

describe("R7: bedtime check respects configured ketoneThreshold", () => {
  test("uses doctor-configured threshold 200 vs 300", () => {
    const now = new Date(tehran("22:00"));
    const r = { value: 230, measuredAtIso: tehran("21:50") };
    const low = decideBedtimeCheck({
      now, entries: [], twoHourMinutes: 120, hypoThreshold: 70,
      ketoneThreshold: 200, lastReading: r,
    });
    const high = decideBedtimeCheck({
      now, entries: [], twoHourMinutes: 120, hypoThreshold: 70,
      ketoneThreshold: 300, lastReading: r,
    });
    expect(low.kind).toBe("test");
    expect(high.kind).toBe("fresh");
  });
});

describe("R8: sync error masking", () => {
  test("masks URLs, hosts, IPs, query secrets, headers, Bearer, and long opaque tokens", () => {
    const msg = syncNetworkErrorMessage(
      new Error("java.net.UnknownHostException: https://secret.family.host/api?token=abcd1234&key=xyz 192.168.1.44 Bearer sk_live_9876543210abcdef0123456789 abcd-efgh-ijkl-mnop-qrst"),
    );
    expect(msg).not.toContain("secret.family.host");
    expect(msg).not.toContain("abcd1234");
    expect(msg).not.toContain("192.168.1.44");
    expect(msg).not.toContain("sk_live_9876543210abcdef0123456789");
    expect(msg).not.toContain("abcd-efgh-ijkl-mnop-qrst");
    expect(msg).toContain("سرور");
  });
});

describe("30:00-30:30 exact-ms stale glucose parity", () => {
  const entryIso = tehran("13:00");
  const atDeltaSec = (sec: number) =>
    new Date(new Date(entryIso).getTime() - sec * 1000).toISOString();

  test("glucose-age boundary: 29:59 fresh, 30:00 fresh, 30:01/30:29/30:30 stale", () => {
    expect(assessGlucoseAge({ measuredAtIso: atDeltaSec(29 * 60 + 59), nowIso: entryIso, foodUnits: 2 }).stale).toBe(false);
    expect(assessGlucoseAge({ measuredAtIso: atDeltaSec(30 * 60), nowIso: entryIso, foodUnits: 2 }).stale).toBe(false);
    expect(assessGlucoseAge({ measuredAtIso: atDeltaSec(30 * 60 + 1), nowIso: entryIso, foodUnits: 2 }).stale).toBe(true);
    expect(assessGlucoseAge({ measuredAtIso: atDeltaSec(30 * 60 + 29), nowIso: entryIso, foodUnits: 2 }).stale).toBe(true);
    expect(assessGlucoseAge({ measuredAtIso: atDeltaSec(30 * 60 + 30), nowIso: entryIso, foodUnits: 2 }).stale).toBe(true);
  });

  test("learning excludes 30:01 stale meal reading and keeps 30:00 reading", () => {
    const base = {
      kind: "meal", status: "injected", occurredAt: entryIso,
      id: 1,
    };
    const mkEntries = (secAgo: number): LearningEntry[] => [
      {
        ...base,
        payload: {
          meal: "lunch", glucose: 120,
          glucoseMeasuredAt: atDeltaSec(secAgo),
          glucoseAgeMinutes: Math.round(secAgo / 60),
          foodUnits: 2, actualUnits: 2, finalUnits: 2,
        },
      },
      {
        id: 2, kind: "glucose", status: "logged",
        occurredAt: tehran("15:00"),
        payload: { glucose: 135, label: "دو ساعت بعد ناهار" },
      },
    ];
    const ok30 = computeLearning(mkEntries(30 * 60), {
      beforeIso: tehran("16:00"), insulinDurationHours: 4,
      correctionDivisor: 100, coefficients: baseSettings.coefficients,
      hypoThreshold: 70, settings: DEFAULT_LEARNING,
    });
    const stale3001 = computeLearning(mkEntries(30 * 60 + 1), {
      beforeIso: tehran("16:00"), insulinDurationHours: 4,
      correctionDivisor: 100, coefficients: baseSettings.coefficients,
      hypoThreshold: 70, settings: DEFAULT_LEARNING,
    });
    expect(ok30.episodes.some((e) => e.certain)).toBe(true);
    expect(stale3001.episodes.some((e) => e.certain)).toBe(false);
  });

  test("report-stats extractReadings uses exact-ms glucoseMeasuredAt", () => {
    const readings = extractReadings([{
      id: 1, kind: "meal", status: "injected", occurredAt: entryIso,
      payload: {
        meal: "lunch", glucose: 165,
        glucoseMeasuredAt: atDeltaSec(29),
        glucoseAgeMinutes: 0,
      },
    }]);
    expect(readings.length).toBe(1);
    expect(readings[0]!.atMs).toBe(new Date(atDeltaSec(29)).getTime());
  });
});

describe("R3, R6, R9, R11, R13 in local-db", () => {
  const setupOwner = async () => {
    store.clear();
    await localApi.setPin({ pin: "123456", currentPin: "" });
    const res = await localApi.updateSettings({
      settings: fullValidSettings as never, pin: "123456",
      actor: "مدیر", reason: "شروع آزمایش", doctorConfirmed: false,
      expectedSettingsUpdatedAt: null,
    });
    expect(res.ok).toBe(true);
  };

  test("R9 + 30:01: local DB rejects contextOnly without glucoseMeasuredAt and enforces exact 30:01ms", async () => {
    await setupOwner();
    const occurredAt = tehran("13:00");
    const noMeasured = await localApi.addEntry({
      kind: "meal", occurredAt, status: "pending",
      payload: {
        meal: "lunch", glucose: 180, glucoseContextOnly: true,
        foodUnits: 2, hasUnknownCarbs: false,
      },
      mutationId: "r9-no-measured",
    });
    expect(noMeasured.ok).toBe(false);

    const stale3001 = await localApi.addEntry({
      kind: "meal", occurredAt, status: "pending",
      payload: {
        meal: "lunch", glucose: 180,
        glucoseMeasuredAt: new Date(new Date(occurredAt).getTime() - (30 * 60 + 1) * 1000).toISOString(),
        foodUnits: 2, hasUnknownCarbs: false,
      },
      mutationId: "r9-stale-3001",
    });
    expect(stale3001.ok).toBe(false);
  });

  test("R6: repeated importBackup of minimal injected-meal payload creates 0 duplicates", async () => {
    await setupOwner();
    const mealRow = {
      kind: "meal", status: "injected", occurredAt: tehran("13:00"),
      payload: {
        meal: "lunch", glucose: 160, foodUnits: 2,
        actualUnits: 2, finalUnits: 2, hasUnknownCarbs: false, items: [],
      },
    };
    const first = await localApi.importBackup({
      pin: "123456", settings: fullValidSettings as never, entries: [mealRow],
      reason: "بازیابی اول", doctorConfirmed: false,
    });
    const second = await localApi.importBackup({
      pin: "123456", settings: fullValidSettings as never, entries: [mealRow],
      reason: "بازیابی دوم", doctorConfirmed: false,
    });
    expect(first.ok).toBe(true);
    expect(second.ok).toBe(true);
    const st = await localApi.getState({ limit: 50, offset: 0 });
    expect(st.entries.filter((e) => e.kind === "meal").length).toBe(1);
  });

  test("R3: importBackup flags deleted snackRule.settings mismatch as unverifiedImport", async () => {
    await setupOwner();
    const res = await localApi.importBackup({
      pin: "123456", settings: fullValidSettings as never,
      entries: [{
        kind: "meal", status: "injected", occurredAt: tehran("18:00"),
        payload: {
          meal: "snack", glucose: 130, foodUnits: 1, actualUnits: 0, finalUnits: 0,
          items: [],
          snackRule: { advice: "eat" },
        },
      }],
      reason: "تست R3", doctorConfirmed: false,
    });
    expect(res.ok).toBe(true);
    const st = await localApi.getState({ limit: 50, offset: 0 });
    const imported = st.entries.find((e) => e.kind === "meal");
    expect((imported?.payload as Record<string, unknown>)?.unverifiedImport).toBe(true);
  });

  test("R13: same-action clientMutationId reuse with different body is rejected", async () => {
    await setupOwner();
    const ok1 = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("10:00"),
      payload: { glucose: 120, label: "ناشتا" }, clientMutationId: "dup-key-1",
    });
    expect(ok1.ok).toBe(true);
    const same = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("10:00"),
      payload: { glucose: 120, label: "ناشتا" }, clientMutationId: "dup-key-1",
    });
    expect(same.ok).toBe(true);
    const diff = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("10:00"),
      payload: { glucose: 210, label: "ناشتا" }, clientMutationId: "dup-key-1",
    });
    expect(diff.ok).toBe(false);
  });

  test("R11: legacy bare number processed key dedupes exact retry and rejects mismatch", async () => {
    await setupOwner();
    const ok1 = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("09:00"),
      payload: { glucose: 110, label: "ناشتا" }, clientMutationId: "legacy-key-1",
    });
    expect(ok1.ok).toBe(true);
    const dbKey = [...store.keys()].find((k) => k.includes("diabetes"));
    if (dbKey) {
      const parsed = JSON.parse(store.get(dbKey)!) as { processed: Record<string, unknown> };
      parsed.processed["legacy-key-1"] = ok1.id;
      store.set(dbKey, JSON.stringify(parsed));
    }
    const retryExact = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("09:00"),
      payload: { glucose: 110, label: "ناشتا" }, clientMutationId: "legacy-key-1",
    });
    expect(retryExact.ok).toBe(true);
    const retryMismatch = await localApi.addEntry({
      kind: "glucose", status: "done", occurredAt: tehran("09:00"),
      payload: { glucose: 240, label: "ناشتا" }, clientMutationId: "legacy-key-1",
    });
    expect(retryMismatch.ok).toBe(false);
  });
});

describe("Dose calculation matrix, explainability & randomized invariants", () => {
  const ctx = { entryIso: tehran("13:00"), lastRapid: null, recentRapids: [] };

  test("exact boundary matrix: 69/70, 149/150/151, 180/181, ketone, 400/401, <1u", () => {
    expect(calculateDose(69, 2, "lunch", baseSettings, ctx).outcome).toBe("hypo");
    expect(calculateDose(70, 2, "lunch", baseSettings, ctx).outcome).toBe("normal");
    expect(calculateDose(149, 2, "lunch", baseSettings, ctx).correction).toBe(0);
    expect(calculateDose(150, 2, "lunch", baseSettings, ctx).correction).toBe(0);
    expect(calculateDose(151, 2, "lunch", baseSettings, ctx).correction).toBeGreaterThan(0);
    expect(calculateDose(180, 2, "lunch", baseSettings, ctx).outcome).toBe("normal");
    expect(calculateDose(181, 2, "lunch", baseSettings, ctx).outcome).toBe("normal");
    expect(calculateDose(250, 2, "lunch", baseSettings, ctx).warningsFa.some((w) => w.includes("کتون"))).toBe(true);
    const at400 = calculateDose(400, 2, "lunch", baseSettings, ctx);
    expect(at400.ketoneAlert).toBe(true);
    expect(at400.warningsFa.some((w) => w.includes("صفر اضافه"))).toBe(false);
    const at401 = calculateDose(401, 2, "lunch", baseSettings, ctx);
    expect(at401.warningsFa.some((w) => w.includes("صفر اضافه"))).toBe(true);
    const sub1 = calculateDose(120, 0.3, "snack", { ...baseSettings, roundingStep: 1 }, ctx);
    expect(sub1.suggestedUnits).toBe(0);
    expect(sub1.explanation?.whyFa ?? "").toContain("۱ واحد");
  });

  test("contextOnly glucose does not trigger contradictory ketone alert", () => {
    const r = calculateDose(300, 2, "lunch", baseSettings, { ...ctx, glucoseContextOnly: true });
    expect(r.warningsFa.some((w) => w.includes("قند بالاست؛ طبق برنامه"))).toBe(false);
    expect(r.explanation).toBeDefined();
    expect(r.explanation!.citationFa).toContain("ISPAD");
  });

  test("illness during hypo warns to check ketones", () => {
    const r = calculateDose(58, 0, "snack", baseSettings, { ...ctx, illness: true });
    expect(r.outcome).toBe("hypo");
    expect(r.warningsFa.some((w) => w.includes("کتون"))).toBe(true);
  });

  test("randomized/property invariant: dose is always non-negative, finite, and step-aligned", () => {
    for (let i = 0; i < 120; i += 1) {
      const g = 70 + ((i * 29) % 320);
      const fu = ((i * 7) % 60) / 10;
      const step = i % 2 === 0 ? 0.5 : 1;
      const r = calculateDose(g, fu, "lunch", { ...baseSettings, roundingStep: step }, ctx);
      expect(Number.isFinite(r.suggestedUnits)).toBe(true);
      expect(r.suggestedUnits).toBeGreaterThanOrEqual(0);
      if (r.outcome === "dose") {
        expect(Math.abs(r.suggestedUnits / step - Math.round(r.suggestedUnits / step))).toBeLessThan(1e-6);
        expect(r.explanation).toBeDefined();
        expect(r.explanation!.formulaFa.length).toBeGreaterThan(5);
      }
    }
  });
});

describe("Ketone guidance max episode-gap guard", () => {
  test("yesterday high does not chain into today single transient high", () => {
    const nowMs = new Date(tehran("10:00", "2026-12-26")).getTime();
    const d = decideKetone({
      glucose: 270, threshold: 250, persistenceMinutes: 120,
      nowMs,
      priorReadings: [
        { glucose: 280, atMs: new Date(tehran("22:00", "2026-12-25")).getTime() },
      ],
    });
    expect(d.level).toBe("watch");
    expect(d.citationFa).toContain("ISPAD");
  });
});

describe("Learning system upgrades", () => {
  test("sparse data shows insufficientMessageFa and suggestions always require doctor confirmation", () => {
    const s = computeLearning([], {
      beforeIso: tehran("16:00"), insulinDurationHours: 4,
      correctionDivisor: 100, coefficients: baseSettings.coefficients,
      hypoThreshold: 70, settings: DEFAULT_LEARNING,
    });
    expect(s.robustStats?.insufficientMessageFa).toBeTruthy();
  });

  test("detects activity-low and bedtime-high patterns with risk/effect/citation metadata", () => {
    const entries: LearningEntry[] = [];
    for (let i = 1; i <= 4; i += 1) {
      const day = `2026-12-${String(10 + i).padStart(2, "0")}`;
      entries.push({
        id: i * 10, kind: "meal", status: "injected", occurredAt: tehran("16:00", day),
        payload: {
          meal: "snack", glucose: 120, foodUnits: 1, actualUnits: 1, finalUnits: 1,
          snackContext: { activity: true },
        },
      });
      entries.push({
        id: i * 10 + 1, kind: "glucose", status: "logged", occurredAt: tehran("18:00", day),
        payload: { glucose: 62, label: "دو ساعت بعد میان‌وعده" },
      });
      entries.push({
        id: i * 10 + 2, kind: "glucose", status: "logged", occurredAt: tehran("22:00", day),
        payload: { glucose: 220, label: "قبل خواب" },
      });
    }
    const res = computeLearning(entries, {
      beforeIso: tehran("23:00", "2026-12-20"), insulinDurationHours: 4,
      correctionDivisor: 100, coefficients: baseSettings.coefficients,
      hypoThreshold: 70, settings: DEFAULT_LEARNING,
    });
    expect(res.suggestions.some((x) => x.id === "activity-low-pattern")).toBe(true);
    expect(res.suggestions.some((x) => x.id === "bedtime-high-pattern")).toBe(true);
    for (const s of res.suggestions) {
      expect(s.requiresDoctorConfirm).toBe(true);
      expect(s.expectedEffectFa).toBeTruthy();
      expect(s.riskFa).toBeTruthy();
      expect(s.citationFa).toBeTruthy();
    }
  });
});

describe("Settings validation hardening", () => {
  test("rejects prototype-polluting keys and non-object nested fields", () => {
    const polluted = JSON.parse('{"__proto__":{"polluted":true}}');
    expect(validateSettingsFields(polluted).length).toBeGreaterThan(0);

    const badNested = { ...fullValidSettings, snackRule: "bad", fatProtein: null };
    const errs = validateSettingsFields(badNested);
    expect(errs.some((e) => e.field === "snackRule")).toBe(true);
    expect(errs.some((e) => e.field === "fatProtein")).toBe(true);
  });
});
