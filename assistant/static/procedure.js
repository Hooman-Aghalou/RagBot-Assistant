"use strict";

const byId = (id) => document.getElementById(id);
const phases = {
  idle: "آماده",
  recording: "در حال ضبط صدا",
  transcribing: "در حال تبدیل صدا به متن",
  planning: "در حال آماده‌سازی در برنامه",
  waiting: "منتظر پاسخ شما",
  ready: "آماده بازبینی کاربر",
  completed: "تأیید کاربر انجام شد",
};
const actions = {
  observe: "بررسی صفحه برنامه",
  navigate: "رفتن به صفحه مربوط",
  fill_form: "وارد کردن مقادیر فرم",
  show_review: "نمایش صفحه بازبینی",
};
const outcomes = {
  succeeded: "انجام شد",
  blocked: "به اطلاعات بیشتری نیاز دارد",
  failed: "انجام نشد",
  uncertain: "نتیجه مشخص نیست",
  rejected_stale: "صفحه تغییر کرد و فرمان اجرا نشد",
  rejected_expired: "مهلت فرمان تمام شد",
  rejected_policy: "برنامه اجازه اجرای فرمان را نداد",
  cancelled: "لغو شد",
  not_executed: "اجرا نشد",
};
const labels = {
  recording: "میکروفون روشن شد",
  transcribing: "میکروفون خاموش شد · تبدیل صدا به متن",
  transcript: "متن گفتار",
  discarded: "ضبط کنار گذاشته شد",
  empty: "گفتاری دریافت نشد",
  error: "ضبط یا تبدیل صدا انجام نشد",
  user: "پیام کاربر",
  assistant: "پاسخ دستیار",
  planning: phases.planning,
  waiting: phases.waiting,
  ready: phases.ready,
  completed: phases.completed,
};
const clock = new Intl.DateTimeFormat("fa-IR", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
const digits = new Intl.NumberFormat("fa-IR", { minimumIntegerDigits: 2 });
const pair = new URLSearchParams(location.hash.slice(1));
const token = pair.get("pair");
const events = byId("events");
let lastEvents;
let phase = "idle";
let startedAt = 0;
let stoppedAt = 0;
let limit = 60;
let lastChoices = "";

function showPhase(value) {
  phase = value;
  byId("phase-label").textContent = phases[value];
  for (const step of document.querySelectorAll("[data-phase]")) {
    if (step.dataset.phase === value) step.setAttribute("aria-current", "step");
    else step.removeAttribute("aria-current");
  }
  byId("mic").classList.toggle("on", value === "recording");
  byId("mic").classList.toggle("waiting", value === "waiting");
  byId("mic-label").textContent = value === "recording" ? "میکروفون روشن"
    : value === "waiting" ? "میکروفون خاموش · منتظر پاسخ شما" : "میکروفون خاموش";
}

function showTimer() {
  const age = phase === "recording" ? performance.now() - startedAt : stoppedAt;
  const seconds = Math.max(0, Math.min(limit, age / 1000));
  const clockValue = (value) => `${digits.format(Math.floor(value / 60))}:${digits.format(Math.floor(value % 60))}`;
  byId("timer").textContent = `${clockValue(seconds)} / ${clockValue(limit)}`;
  byId("audio-fill").style.width = `${seconds / limit * 100}%`;
  byId("audio-fill").classList.toggle("warn", seconds >= limit - 5);
  if (phase === "recording" && seconds >= limit) showPhase("idle");
}

function showChoices(labels) {
  const serialized = JSON.stringify(labels);
  if (serialized === lastChoices) return;
  lastChoices = serialized;
  const choices = byId("choices");
  choices.hidden = labels.length === 0;
  choices.replaceChildren(...labels.map((label) => {
    const option = document.createElement("li");
    const text = document.createElement("bdi");
    text.textContent = label;
    option.append(text);
    return option;
  }));
}

function showEvents(items) {
  const serialized = JSON.stringify(items);
  if (serialized === lastEvents) return;
  lastEvents = serialized;
  byId("transcript").textContent = items.findLast((event) => event.kind === "transcript")?.text
    ?? "هنوز گفتاری ثبت نشده است.";
  byId("reply").textContent = items.findLast((event) => event.kind === "assistant")?.text
    ?? "هنوز پاسخی ثبت نشده است.";
  if (!items.length) {
    const empty = document.createElement("li");
    empty.className = "placeholder";
    empty.textContent = "رویدادهای همین گفت‌وگو اینجا نمایش داده می‌شوند.";
    events.replaceChildren(empty);
    return;
  }
  const follow = events.scrollHeight - events.scrollTop - events.clientHeight < 16;
  events.replaceChildren(...items.map((event) => {
    const row = document.createElement("li");
    const timestamp = document.createElement("time");
    const date = new Date(event.at * 1000);
    timestamp.dateTime = date.toISOString();
    timestamp.textContent = clock.format(date);
    row.append(timestamp);
    if (event.kind === "action") {
      row.className = event.outcome === "succeeded" ? "action" : "warning";
      row.append(`${actions[event.operation] ?? "عملیات در برنامه"} · ${outcomes[event.outcome] ?? "نتیجه مشخص نیست"}`);
    } else {
      if (["discarded", "empty", "error", "waiting"].includes(event.kind)) row.className = "warning";
      row.append(labels[event.kind]);
      if (event.text) {
        const words = document.createElement("bdi");
        words.textContent = event.text;
        row.append(" · ", words);
      }
    }
    return row;
  }));
  if (follow) events.scrollTop = events.scrollHeight;
}

function showOffline(message) {
  stoppedAt = 0;
  showPhase("idle");
  showTimer();
  showEvents([]);
  showChoices([]);
  byId("connection").textContent = message;
}

async function update(timer) {
  try {
    const response = await fetch("./state", {
      headers: { "X-Procedure-Pair": token },
      cache: "no-store",
      signal: AbortSignal.timeout(2500),
    });
    if (response.status === 404 && (await response.json())?.detail === "unpaired") {
      showOffline("اعتبار پیوند همراه پایان یافته است. در دستیار اندروید روی «همراه مرورگر» بزنید و پیوند تازه را اینجا باز کنید.");
      clearInterval(timer);
      return;
    }
    if (!response.ok) throw new Error(response.statusText);
    const state = await response.json();
    limit = state.limit_seconds;
    startedAt = performance.now() - state.elapsed * 1000;
    stoppedAt = state.phase === "transcribing" ? state.elapsed * 1000 : 0;
    showPhase(state.phase);
    showEvents(state.events);
    showChoices(state.choices);
    byId("connection").textContent = "همراه گفت‌وگوی اندروید · برای شروع و پایان ضبط، روی دستیار بزنید.";
  } catch {
    showOffline("ارتباط با گفت‌وگوی اندروید موقتاً قطع شده است. در حال تلاش دوباره…");
  }
  setTimeout(update, 350, timer);
}

showPhase("idle");
window.addEventListener("hashchange", () => location.reload());
if (token) {
  const timer = setInterval(showTimer, 100);
  update(timer);
}
