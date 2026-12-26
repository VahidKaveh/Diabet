/* Unified dose engine: the one place meal/snack/correction/rounding/
 * active-insulin decisions are computed. The client copy drives the
 * display; the identical server copy (server/src/dose-engine.ts) is
 * authoritative and rebuilds every recorded dose from the log.
 *
 * All child-specific numbers come from manager settings (doctor order),
 * never from constants scattered in the UI: meal coefficients, correction
 * threshold/divisor, rounding direction around the threshold, hypo limit
 * and the snack rule. Output for the mother is one clear line — «نزن،
 * لازم نیست», «این‌قدر بزن», «اول قند را دوباره بگیر / از … بپرس» —
 * with a one-sentence reason; the numeric breakdown stays in details.
 *
 * Evidence base (manager settings/README, not the daily path): ADA
 * Standards of Care 2026 children, ISPAD/ISPAE education, NHS children's
 * snack guidance. Fat/protein-heavy food can delay the glucose rise, so
 * it only adds a recheck warning here — never an automatic dose change.
 */
import {
  nextMealWithin2h, snackAdvice, type SnackRuleSettings,
} from "./snack-rule";
import {
  DEFAULT_FAT_PROTEIN, fatProteinExtraUnits,
  type FatProteinSettings,
} from "./fat-protein";

export type MealKey = "breakfast" | "lunch" | "dinner" | "snack";

export interface DoseSettings {
  coefficients: Record<MealKey, number>;
  correctionCoefficient: number | null;
  threshold: number;
  correctionDivisor: number;
  roundingStep: number;
  exactThresholdBehavior: "down" | "up";
  exactThresholdDoctorConfirmed: boolean;
  hypoThreshold: number;
  /** Glucose at/above which the ketone check is shown prominently.
      Manager setting, labeled «نیازمند تأیید پزشک» until confirmed. */
  ketoneThreshold: number;
  ketoneDoctorConfirmed: boolean;
  /** Who the «ask» outcome names (manager setting, e.g. a parent). */
  askContactName: string;
  duplicateHours: number;
  bedtimeTime: string;
  snackRule: SnackRuleSettings;
  /** Delayed fat/protein layer. Extra insulin only when the manager
      explicitly enables it AND marks it doctor-confirmed. */
  fatProtein?: FatProteinSettings;
}

export interface DoseContext {
  hasUnknownCarbs?: boolean;
  activity?: boolean;
  illness?: boolean;
  highFatProtein?: boolean;
  /** Rebuilt late-effect summary level for this meal. */
  fatProteinHigh?: boolean;
  trend?: "falling" | "rising" | "steady" | null;
  /** Zero-unit snack reusing an older reading as context only: that
      reading must not generate a correction dose. */
  glucoseContextOnly?: boolean;
  lastRapid?: { units: number; atIso: string } | null;
  recentRapids?: { units: number; atIso: string }[];
  entryIso: string;
  /** Personal learning state for the snack layer (learning.ts). */
  learning?: {
    iobTrust: number;
    biasUnits: number;
    similarHigh: { startGlucose: number; endGlucose: number; carbsG: number } | null;
    applyToDose?: boolean;
    doctorConfirmed?: boolean;
  } | null;
  nextMealUnlogged?: boolean;
  pendingInsulin?: boolean;
  /** Carbs (g) of recent zero-dose carb snacks in the insulin window:
      repeated small snacks must not silently accumulate (B10). */
  recentZeroDoseCarbG?: number;
}

export type DoseOutcome = "hypo" | "no_separate" | "normal" | "recheck" | "ask";

export interface DoseResult {
  outcome: DoseOutcome;
  suggestedUnits: number;
  formulaUnits: number;
  learningSuggestion: { units: number; outcome: string; reasonFa: string } | null;
  /** Plain formula result before the snack rule. */
  normalFinalUnits: number;
  foodInsulin: number;
  correction: number;
  /** Explicit manager/doctor extra units for fat/protein; 0 by default. */
  fatProteinExtraUnits: number;
  raw: number;
  direction: "up" | "down";
  exactThreshold: boolean;
  reasonFa: string;
  activeInsulin: number | null;
  minutesSinceRapid: number | null;
  duplicateWarning: boolean;
  /** Learned trust applied to active insulin (1 = fixed model). */
  iobTrust: number;
  /** True at/above the manager ketone threshold: UI must show the
      prominent ketone action card, not only a line in the warnings. */
  ketoneAlert: boolean;
  warningsFa: string[];
  /** Transparent, mother-readable breakdown of how this result was derived. */
  explanation?: {
    countedFa: string;
    formulaFa: string;
    whyFa: string;
    uncertainFa: string[];
    citationFa: string;
  };
}

const faStep = (n: number): string =>
  String(Math.round(n * 100) / 100)
    .replace(/\d/g, (d) => "۰۱۲۳۴۵۶۷۸۹"[Number(d)] ?? d)
    .replace(".", "٫");

export function calculateDose(
  glucose: number,
  foodUnits: number,
  meal: MealKey,
  s: DoseSettings,
  ctx: DoseContext,
): DoseResult {
  const coefficient = Object.prototype.hasOwnProperty.call(s.coefficients, meal)
    ? s.coefficients[meal] : Number.NaN;
  if (!Number.isFinite(coefficient) || coefficient <= 0
    || !Number.isFinite(glucose) || !Number.isFinite(foodUnits)
    || !Number.isFinite(s.roundingStep) || s.roundingStep <= 0
    || !Number.isFinite(s.correctionDivisor) || s.correctionDivisor <= 0
    || !Number.isFinite(s.threshold)) {
    return {
      outcome: "ask", suggestedUnits: 0, formulaUnits: 0,
      learningSuggestion: null, normalFinalUnits: 0,
      foodInsulin: 0, correction: 0, fatProteinExtraUnits: 0, raw: 0,
      direction: "down", exactThreshold: false,
      reasonFa: "وعده یا ضریب غذا مشخص نیست؛ از تیم درمان بپرس.",
      activeInsulin: null, minutesSinceRapid: null,
      duplicateWarning: false, ketoneAlert: false,
      warningsFa: ["وعده یا ضریب غذا مشخص نیست؛ این حساب قابل اعتماد نیست."],
      iobTrust: 1,
    };
  }
  const corrCoeff = s.correctionCoefficient ?? coefficient;
  const foodInsulin = foodUnits * coefficient;
  const correction = ctx.glucoseContextOnly ? 0
    : glucose > s.threshold
      ? ((glucose - s.threshold) / s.correctionDivisor) * corrCoeff : 0;
  const fatProteinSettings = s.fatProtein ?? DEFAULT_FAT_PROTEIN;
  const fatExtra = fatProteinExtraUnits(
    ctx.fatProteinHigh === true || ctx.highFatProtein === true,
    fatProteinSettings);
  const step = s.roundingStep;
  /* Fat/protein extra is added AFTER formula rounding, in whole pen
     steps, and is exempt from snack IOB subtraction — otherwise a
     doctor-confirmed extra silently rounds away (audit B11). */
  const fatExtraStep = fatExtra > 0
    ? Math.ceil(fatExtra / step - 1e-9) * step : 0;
  const raw = foodInsulin + correction;
  const exactThreshold = glucose === s.threshold;
  /* Exactly at the threshold the stated regimen rounds DOWN with no
     correction; «up» applies only when a doctor confirmed it (B9). */
  const direction = ctx.glucoseContextOnly ? "down"
    : glucose > s.threshold ? "up"
    : glucose < s.threshold ? "down"
    : s.exactThresholdDoctorConfirmed ? s.exactThresholdBehavior : "down";
  const normalFinalUnits = Math.max(0, direction === "up"
    ? Math.ceil(raw / step - 1e-9) * step
    : Math.floor(raw / step + 1e-9) * step) + fatExtraStep;

  const warningsFa: string[] = [];
  const ketoneAlert = glucose >= s.ketoneThreshold;
  if (ketoneAlert) {
    warningsFa.push(ctx.glucoseContextOnly
      ? "قند قبلی بالا بوده؛ قبل از هر تصمیم اصلاحی، قند تازه بگیر و اگر هنوز بالا یا بیمار بود، کتون را بررسی کن."
      : "قند بالاست؛ اصلاحی طبق دستور پزشک و ۲ ساعت دیگر قند را دوباره بگیر. "
        + "اگر آن وقت هم بالا بود یا بیمار/علامت‌دار بود، کتون تست می‌شود.");
  }
  if (glucose > 400) warningsFa.push("قند خیلی بزرگ است؛ یک صفر اضافه ننوشتی؟");
  if (foodUnits > 10) warningsFa.push("جمع غذا خیلی زیاد است؛ مقدارها درست است؟");
  if (ctx.hasUnknownCarbs) {
    warningsFa.push("خوراکی نامشخص در حساب نیامده و صفر حساب نشده است؛ عکس برچسب را نگه دار و از تیم درمان بپرس.");
  }
  if (ctx.highFatProtein || ctx.fatProteinHigh) {
    warningsFa.push("این غذا چربی/پروتئین زیادی دارد؛ قند ممکن است دیرتر و طولانی‌تر بالا برود.");
  }
  if (fatExtraStep > 0) {
    warningsFa.push(`برای اثر دیررس، طبق تنظیم صریح مدیر/دکتر ${faStep(fatExtraStep)} واحد انسولین اضافه جدا از حساب غذا آمده است.`);
  }
  if ((ctx.recentZeroDoseCarbG ?? 0) >= 15 && foodUnits > 0) {
    warningsFa.push("در چند ساعت گذشته میان‌وعده‌های کربوهیدراتی بدون انسولین جدا ثبت شده و جمعشان به حدود یک واحد غذا رسیده است؛ این بار را با دقت حساب کن و اگر تکرار می‌شود از تیم درمان بپرس.");
  }
  if (ctx.pendingInsulin) {
    warningsFa.push("یک انسولین ثبت شده ولی هنوز معلوم نیست زده شده یا نه؛ اول همان را روشن کن.");
  }
  if (exactThreshold && !s.exactThresholdDoctorConfirmed) {
    warningsFa.push("قند دقیقاً روی مرز است و رفتار مرز هنوز از دکتر پرسیده نشده است.");
  }
  if (glucose < s.hypoThreshold && ctx.illness) {
    warningsFa.push("کودک بیمار است و قند پایین است؛ پس از درمان افت قند، طبق برنامه روز بیماری کتون را هم بررسی کن.");
  }

  const minutesSinceRapid = ctx.lastRapid
    ? (new Date(ctx.entryIso).getTime() - new Date(ctx.lastRapid.atIso).getTime()) / 60000
    : null;

  const carbsG = Math.round(foodUnits * 15);
  const buildExplanation = (
    whyFa: string,
    extraUncertain: string[] = [],
  ): NonNullable<DoseResult["explanation"]> => {
    const uncertainFa: string[] = [...extraUncertain];
    if (ctx.hasUnknownCarbs) {
      uncertainFa.push("بخشی از کربوهیدرات نامشخص است و صفر حساب نشده است.");
    }
    if (ctx.highFatProtein || ctx.fatProteinHigh) {
      uncertainFa.push("چربی/پروتئین بالا ممکن است قند را ۳ تا ۵ ساعت بعد بالا ببرد.");
    }
    if (ctx.pendingInsulin) {
      uncertainFa.push("انسولین قبلی در صف تأیید است؛ انسولین فعال واقعی قطعی نیست.");
    }
    if (ctx.glucoseContextOnly) {
      uncertainFa.push("قند قبلی فقط برای اطلاع آمده و به‌جای تست تازه برای اصلاحی استفاده نشده است.");
    }
    if (exactThreshold && !s.exactThresholdDoctorConfirmed) {
      uncertainFa.push("جهت گرد کردن روی مرز دقیق هنوز توسط پزشک تأیید نشده است.");
    }
    return {
      countedFa: `قند ${faStep(glucose)} · غذا ${faStep(foodUnits)} واحد (حدود ${faStep(carbsG)} گرم کربوهیدرات)`,
      formulaFa: ctx.glucoseContextOnly
        ? "خوراکی بدون واحد با قند قبلی: فرمول اصلاحی اجرا نشد."
        : `غذا: ${faStep(foodUnits)} × ${faStep(coefficient)} = ${faStep(foodInsulin)} | اصلاحی: ${correction > 0 ? `(${faStep(glucose)} − ${faStep(s.threshold)}) ÷ ${faStep(s.correctionDivisor)} × ${faStep(corrCoeff)} = ${faStep(correction)}` : "۰"} | خام: ${faStep(raw)} | گام قلم: ${faStep(step)} (${direction === "up" ? "رو به بالا" : "رو به پایین"})${fatExtraStep > 0 ? ` + ${faStep(fatExtraStep)} چربی/پروتئین` : ""}`,
      whyFa,
      uncertainFa,
      citationFa: "تنظیمات پزشک معالج همیشه مقدم است. مرجع عمومی: ISPAD 2022/2024، ADA Standards of Care 2025/2026.",
    };
  };

  if (glucose < s.hypoThreshold) {
    return {
      outcome: "hypo", suggestedUnits: 0, formulaUnits: normalFinalUnits,
      learningSuggestion: null, normalFinalUnits,
      foodInsulin, correction, fatProteinExtraUnits: fatExtraStep, raw, direction, exactThreshold,
      reasonFa: "قند زیر حد افت است؛ اول حالت افت قند.",
      activeInsulin: null, minutesSinceRapid,
      duplicateWarning: false, ketoneAlert, warningsFa, iobTrust: 1,
      explanation: buildExplanation("قند زیر حد افت تنظیم‌شده است؛ تا رفع افت هیچ انسولینی پیشنهاد نمی‌شود."),
    };
  }

  if (meal !== "snack") {
    if (ctx.recentRapids?.length && minutesSinceRapid !== null
      && minutesSinceRapid < s.snackRule.insulinDurationHours * 60) {
      warningsFa.push("هنوز از انسولین سریع قبلی اثر مانده است؛ دوز وعده طبق دستور پزشک است و اپ خودش کم نمی‌کند. اگر این وعده زودتر از معمول است از تیم درمان بپرس.");
    }
    const recentMinutes = (ctx.recentRapids ?? [])
      .filter((d) => d.units > 0)
      .map((d) => (new Date(ctx.entryIso).getTime()
        - new Date(d.atIso).getTime()) / 60000)
      .filter(Number.isFinite);
    const nearestRapidMinutes = minutesSinceRapid !== null
      ? minutesSinceRapid
      : recentMinutes.length
        ? recentMinutes.reduce((a, b) => (Math.abs(b) < Math.abs(a) ? b : a))
        : null;
    const duplicateWarning = normalFinalUnits > 0
      && nearestRapidMinutes !== null
      && Math.abs(nearestRapidMinutes) < s.duplicateHours * 60;
    const mealReason = normalFinalUnits === 0
      ? raw > 0
        ? `حساب خام کمتر از یک گام قلم (${faStep(step)} واحد) شد و صفر می‌شود؛ حدود ${faStep(carbsG)} گرم کربوهیدرات این وعده پوشش انسولین جدا نمی‌گیرد.`
        : "حساب دستور پزشک صفر شد؛ انسولین لازم نیست."
      : "بر اساس دستور پزشک و مقدار غذا حساب شد.";
    return {
      outcome: normalFinalUnits === 0 ? "no_separate" : "normal",
      suggestedUnits: normalFinalUnits, formulaUnits: normalFinalUnits,
      learningSuggestion: null, normalFinalUnits,
      foodInsulin, correction, fatProteinExtraUnits: fatExtraStep, raw, direction, exactThreshold,
      reasonFa: mealReason,
      activeInsulin: null, minutesSinceRapid, duplicateWarning, ketoneAlert, warningsFa, iobTrust: 1,
      explanation: buildExplanation(mealReason, normalFinalUnits === 0 && raw > 0
        ? [`کسر خام ${faStep(raw)} واحد به‌علت گام قلم (${faStep(step)}) پوشش نگرفت.`] : []),
    };
  }

  if (ctx.glucoseContextOnly && foodUnits === 0 && !ctx.hasUnknownCarbs && !ctx.illness) {
    const ctxReason = glucose >= s.ketoneThreshold
      ? "خوراکی بدون واحد است، ولی قند قبلی بالا بوده است؛ قند تازه بگیر تا اصلاحی و کتون روشن شود."
      : "خوراکی بدون واحد است و قند قبلی فقط برای اطلاع است؛ انسولین جدا نمی‌خواهد و تست تازه لازم نیست.";
    return {
      outcome: "no_separate", suggestedUnits: 0, formulaUnits: 0,
      learningSuggestion: null, normalFinalUnits: 0,
      foodInsulin, correction, fatProteinExtraUnits: fatExtraStep, raw,
      direction, exactThreshold,
      reasonFa: ctxReason,
      activeInsulin: null, minutesSinceRapid,
      duplicateWarning: false, ketoneAlert, warningsFa, iobTrust: 1,
      explanation: buildExplanation(ctxReason),
    };
  }
  const advice = snackAdvice({
    glucose, foodUnits, rawDose: raw,
    normalFinalUnits: normalFinalUnits - fatExtraStep,
    roundingStep: step, direction,
    hasUnknownCarbs: ctx.hasUnknownCarbs === true,
    hypoThreshold: s.hypoThreshold,
    lastRapid: ctx.lastRapid ?? null, recentRapids: ctx.recentRapids,
    entryIso: ctx.entryIso, rule: s.snackRule,
    askContactName: s.askContactName,
    nextMealWithin2h: nextMealWithin2h(ctx.entryIso, s.bedtimeTime),
    activity: ctx.activity, illness: ctx.illness, trend: ctx.trend ?? null,
    learning: ctx.learning ?? null,
    nextMealUnlogged: ctx.nextMealUnlogged,
    pendingInsulin: ctx.pendingInsulin,
  });
  /* Doctor-confirmed fat/protein extra rides on top of the snack
     decision; ask/recheck never carry an actionable dose. */
  if (fatExtraStep > 0
    && (advice.outcome === "normal" || advice.outcome === "no_separate")) {
    advice.suggestedUnits += fatExtraStep;
    if (advice.outcome === "no_separate") advice.outcome = "normal";
  }
  const duplicateWarning = advice.suggestedUnits > 0 && minutesSinceRapid !== null
    && Math.abs(minutesSinceRapid) < s.duplicateHours * 60;
  return {
    outcome: advice.outcome, suggestedUnits: advice.suggestedUnits,
    formulaUnits: advice.formulaUnits + fatExtraStep,
    learningSuggestion: advice.learningSuggestion,
    normalFinalUnits, foodInsulin, correction, fatProteinExtraUnits: fatExtraStep, raw, direction,
    exactThreshold, reasonFa: advice.reasonFa,
    activeInsulin: advice.activeInsulin,
    minutesSinceRapid: advice.minutesSinceRapid,
    duplicateWarning, ketoneAlert, warningsFa, iobTrust: advice.iobTrust,
    explanation: buildExplanation(
      advice.reasonFa,
      advice.activeInsulin !== null && advice.activeInsulin > 0
        ? [`انسولین فعال برآوردی: ${faStep(advice.activeInsulin)} واحد (مدل ${faStep(s.snackRule.insulinDurationHours)} ساعته).`]
        : [],
    ),
  };
}

/** Label food: total carbohydrate grams for a stated amount, scaled to
 *  what was eaten. 15 g carbohydrate = 1 food unit. Unknown carbohydrate
 *  is handled by callers as unknown, never passed here as zero. */
export function labelFoodUnits(
  labelCarbsG: number, labelAmount: number, eatenAmount: number,
): number | null {
  if (!Number.isFinite(labelCarbsG) || !Number.isFinite(labelAmount)
    || !Number.isFinite(eatenAmount)
    || !(labelAmount > 0) || labelCarbsG < 0 || eatenAmount < 0) return null;
  return (labelCarbsG / 15) * (eatenAmount / labelAmount);
}

/** Tehran calendar day key (YYYY-MM-DD) for an instant, whatever the
 *  device timezone is. Used for day grouping and once-a-day guards. */
export function tehranDayKey(iso: string): string {
  if (!Number.isFinite(new Date(iso).getTime())) return "";
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Tehran", year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(new Date(iso));
  const get = (t: string) => parts.find((x) => x.type === t)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}
