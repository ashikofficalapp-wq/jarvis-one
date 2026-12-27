window.ARAX_POWERS = window.ARAX_POWERS || [];

(function(){ var module={exports:{}}; var exports=module.exports;
// add_days — NOVA Powers Library (pre-installed). Kisi tarikh me din jod/ghatakar nayi tarikh aur uska weekday batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "add_days",
  description: "Adds/subtracts days to a date and tells the new date and its weekday.",
  keywords: ["add days","add days","date plus days","date after 10 days"],
  argsHint: "date: 'YYYY-MM-DD', days: number",
  sampleArgs: {"date":"2026-11-07","days":10},
  expect: "2026-11-17",
  handler: function (args) {
    const d = parseDateSafe(args.date);
    const n = Number(args.days);
    if (!d || isNaN(n)) return "Error: give the date as 'YYYY-MM-DD' and days as a number.";
    d.setDate(d.getDate() + Math.trunc(n));
    const iso = d.toISOString().slice(0, 10);
    return `${args.date} ${n >= 0 ? "after" : "before"} ${n} days: ${iso} (${d.toLocaleDateString("en-IN", { weekday: "long" })})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// add_numbers — NOVA Powers Library (pre-installed). Numbers ki list ka jod (sum) nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "add_numbers",
  description: "Finds the sum (total) of a list of numbers.",
  keywords: ["add","sum","plus","jod","total"],
  argsHint: "numbers: number[]",
  sampleArgs: {"numbers":[5,10,15]},
  expect: "30",
  handler: function (args) {
    const nums = Array.isArray(args.numbers) ? args.numbers.map(Number) : String(args.numbers || "").split(/[,\s]+/).filter(Boolean).map(Number);
    if (!nums.length || nums.some(isNaN)) return "Error: give a proper list of numbers, like [5, 10, 15].";
    const sum = nums.reduce((a, b) => a + b, 0);
    return `Jod (sum): ${nums.join(" + ")} = ${parseFloat(sum.toPrecision(10))}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// age_calculator — NOVA Powers Library (pre-installed). Janm tarikh (DOB) se asal umr — saal, mahine, din — nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "age_calculator",
  description: "Finds the real age from the date of birth (DOB) - years, months, days.",
  keywords: ["age","umr","age calculator","how old","date of birth"],
  argsHint: "dob: 'YYYY-MM-DD'",
  sampleArgs: {"dob":"2000-06-15"},
  expect: "saal",
  handler: function (args) {
    const dob = parseDateSafe(args.dob);
    if (!dob) return "Error: give dob in 'YYYY-MM-DD' format, like 2000-06-15.";
    const now = new Date();
    if (dob > now) return "Error: the DOB is ahead of today.";
    let y = now.getFullYear() - dob.getFullYear(), m = now.getMonth() - dob.getMonth(), d = now.getDate() - dob.getDate();
    if (d < 0) { m--; d += new Date(now.getFullYear(), now.getMonth(), 0).getDate(); }
    if (m < 0) { y--; m += 12; }
    const days = Math.floor((now - dob) / 86400000);
    return `Age: ${y} years, ${m} months, ${d} days (total ${days.toLocaleString("en-IN")} days). Next birthday: ${new Date(now.getFullYear() + (now > new Date(now.getFullYear(), dob.getMonth(), dob.getDate()) ? 1 : 0), dob.getMonth(), dob.getDate()).toDateString()}.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// anagram_check — NOVA Powers Library (pre-installed). Batata hai do shabdon/text anagram hain ya nahi.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "anagram_check",
  description: "Tells whether two words/texts are anagrams of each other or not.",
  keywords: ["anagram","anagram check"],
  argsHint: "a: string, b: string",
  sampleArgs: {"a":"listen","b":"silent"},
  expect: "anagram",
  handler: function (args) {
    const norm = (s) => String(s || "").toLowerCase().replace(/[^a-z0-9]/g, "").split("").sort().join("");
    const a = norm(args.a), b = norm(args.b);
    if (!a || !b) return "Error: give both texts a and b.";
    return a === b ? `Yes! '${args.a}' and '${args.b}' are anagrams - they are made of the same letters.` : `No, '${args.a}' and '${args.b}' are not anagrams.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// average_numbers — NOVA Powers Library (pre-installed). List ka average (mean), median, mode, min aur max batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "average_numbers",
  description: "Tells the average (mean), median, mode, min and max of a list.",
  keywords: ["average","mean","median","mode","ausat"],
  argsHint: "numbers: number[]",
  sampleArgs: {"numbers":[10,20,30]},
  expect: "20",
  handler: function (args) {
    const nums = (Array.isArray(args.numbers) ? args.numbers.map(Number) : String(args.numbers || "").split(/[,\s]+/).filter(Boolean).map(Number)).filter((n) => !isNaN(n));
    if (!nums.length) return "Error: give a list of numbers.";
    const sorted = [...nums].sort((a, b) => a - b);
    const mean = nums.reduce((a, b) => a + b, 0) / nums.length;
    const mid = Math.floor(sorted.length / 2);
    const median = sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
    const freq = {}; let mode = sorted[0], best = 0;
    for (const n of nums) { freq[n] = (freq[n] || 0) + 1; if (freq[n] > best) { best = freq[n]; mode = n; } }
    const f = (n) => parseFloat(n.toPrecision(8));
    return `Average (mean): ${f(mean)} | Median: ${f(median)} | Mode: ${f(mode)} | Sabse chhota: ${f(sorted[0])} | Sabse bada: ${f(sorted[sorted.length - 1])} | Kul numbers: ${nums.length}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// binary_codec — NOVA Powers Library (pre-installed). Text ko binary (0/1) me badalta hai ya binary ko text me.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "binary_codec",
  description: "Converts text into binary (0/1) or binary into text.",
  keywords: ["binary","text to binary","binary to text","0 1 code"],
  argsHint: "text: string, mode: 'encode'|'decode'",
  sampleArgs: {"text":"Hi","mode":"encode"},
  expect: "01001000",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t) return "Error: text do.";
    if (String(args.mode || "encode").toLowerCase() === "decode") {
      const bytes = t.trim().split(/\s+/).map((b) => parseInt(b, 2));
      if (bytes.some(isNaN)) return "Error: give valid binary (8-bit groups, separated by spaces).";
      return String.fromCharCode(...bytes);
    }
    return [...t].map((c) => c.charCodeAt(0).toString(2).padStart(8, "0")).join(" ");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// bio_generator — NOVA Powers Library (pre-installed). Role aur keywords se Instagram/YouTube bio ke options banata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "bio_generator",
  description: "Creates Instagram/YouTube bio options from a role and keywords.",
  keywords: ["bio generator","make a bio","instagram bio","profile bio"],
  argsHint: "role: string, keywords?: string",
  sampleArgs: {"role":"video editor","keywords":"AI, Python"},
  expect: "Bio options:",
  handler: function (args) {
    const role = String(args.role || "").trim();
    if (!role) return "Error: role do, jaise 'video editor'.";
    const kw = String(args.keywords || "").trim();
    const bios = [
      `🎬 ${role}${kw ? ` | ${kw}` : ""}\n📩 DM for collab\n👇 Watch the latest video`,
      `🚀 ${role} — learning something new every day${kw ? ` (${kw})` : ""}\n📍 India\n✨ Follow for daily tips`,
      `${role} 💻${kw ? ` • ${kw}` : ""}\n🎯 Helping creators grow\n⬇️ Nayi video har hafte`,
    ];
    return "Bio options:\n" + bios.map((b, i) => `--- Option ${i + 1} ---\n${b}`).join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// bmi_calculator — NOVA Powers Library (pre-installed). Height aur wajan se BMI aur category batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "bmi_calculator",
  description: "Tells BMI and its category from height and weight.",
  keywords: ["bmi","body mass index","weight check","motapa check"],
  argsHint: "weight_kg: number, height_cm: number",
  sampleArgs: {"weight_kg":70,"height_cm":175},
  expect: "BMI",
  handler: function (args) {
    const w = Number(args.weight_kg), h = Number(args.height_cm) / 100;
    if (!w || !h) return "Error: give weight_kg and height_cm.";
    const bmi = w / (h * h);
    const cat = bmi < 18.5 ? "Kam wajan (Underweight)" : bmi < 25 ? "Normal (fine)" : bmi < 30 ? "Zyada wajan (Overweight)" : "Motapa (Obese)";
    return `BMI: ${bmi.toFixed(1)} — Category: ${cat}. (Weight ${w} kg, height ${args.height_cm} cm.) This is general information, not a doctor's advice.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// bmr_calories — NOVA Powers Library (pre-installed). BMR aur roz ki calorie zaroorat (TDEE) estimate karta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "bmr_calories",
  description: "Estimates BMR and the daily calorie need (TDEE).",
  keywords: ["bmr","calories","daily calories","tdee","calorie calculator"],
  argsHint: "weight_kg: number, height_cm: number, age: number, gender: 'male'|'female', activity?: 'sedentary'|'light'|'moderate'|'active'",
  sampleArgs: {"weight_kg":70,"height_cm":175,"age":25,"gender":"male","activity":"moderate"},
  expect: "BMR",
  handler: function (args) {
    const w = Number(args.weight_kg), h = Number(args.height_cm), a = Number(args.age);
    if (!w || !h || !a) return "Error: give weight_kg, height_cm and age.";
    const base = 10 * w + 6.25 * h - 5 * a + (String(args.gender || "male").toLowerCase() === "female" ? -161 : 5);
    const mult = { sedentary: 1.2, light: 1.375, moderate: 1.55, active: 1.725 }[String(args.activity || "moderate").toLowerCase()] || 1.55;
    return `BMR: ${Math.round(base)} calories/day (without activity) | Daily need (TDEE, ${args.activity || "moderate"} activity): about ${Math.round(base * mult)} calories. This is an estimate.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// caesar_cipher — NOVA Powers Library (pre-installed). Caesar cipher se text ko shift karke encode/decode karta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "caesar_cipher",
  description: "Encodes/decodes text by shifting it with a Caesar cipher.",
  keywords: ["caesar cipher","cipher","shift code","secret code"],
  argsHint: "text: string, shift: number, mode: 'encode'|'decode'",
  sampleArgs: {"text":"abc","shift":2,"mode":"encode"},
  expect: "cde",
  handler: function (args) {
    const t = String(args.text || "");
    let shift = Math.trunc(Number(args.shift) || 0) % 26;
    if (String(args.mode || "encode").toLowerCase() === "decode") shift = -shift;
    if (!t) return "Error: text do.";
    return t.replace(/[a-zA-Z]/g, (c) => {
      const base = c <= "Z" ? 65 : 97;
      return String.fromCharCode(((c.charCodeAt(0) - base + shift + 26) % 26) + base);
    });
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// caption_stats — NOVA Powers Library (pre-installed). Caption ka hisaab deta hai — characters, words, hashtags, mentions (Instagram limits ke saath).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "caption_stats",
  description: "Gives the count of a caption - characters, words, hashtags, mentions (with Instagram limits).",
  keywords: ["caption count","caption stats","caption kitna bada"],
  argsHint: "caption: string",
  sampleArgs: {"caption":"Hello #ai #jarvis @userzx_01"},
  expect: "Hashtags: 2",
  handler: function (args) {
    const t = String(args.caption || "");
    if (!t) return "Error: caption do.";
    const hashtags = (t.match(/#[\p{L}0-9_]+/gu) || []).length;
    const mentions = (t.match(/@[\w.]+/g) || []).length;
    const words = t.trim().split(/\s+/).filter(Boolean).length;
    return `Caption stats — Characters: ${t.length}/2200 | Words: ${words} | Hashtags: ${hashtags}/30 | Mentions: ${mentions} | Lines: ${t.split("\n").length}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// cat_fact — NOVA Powers Library (pre-installed). Billi (cat) ke baare me ek random mazedaar fact deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "cat_fact",
  description: "Gives a random fun fact about cats.",
  keywords: ["cat fact","billi fact","about cats"],
  argsHint: "",
  sampleArgs: {},
  expect: "Fact:",
  handler: async function (args) {
    try {
      const d = await fetchJson("https://catfact.ninja/fact", 8000);
      if (d && d.fact) return `Cat Fact: ${d.fact}`;
    } catch (e) { return `Error: the cat fact did not arrive (${e.message}).`; }
    return "Error: the cat fact service is not responding.";
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// change_case — NOVA Powers Library (pre-installed). Text ka case badalta hai (UPPER, lower, Title, camelCase, snake_case, kebab-case).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "change_case",
  description: "Changes the case of text (UPPER, lower, Title, camelCase, snake_case, kebab-case).",
  keywords: ["uppercase","lowercase","title case","camelcase","snake case","case change","bade akshar"],
  argsHint: "text: string, mode: 'upper'|'lower'|'title'|'camel'|'snake'|'kebab'",
  sampleArgs: {"text":"hello world from nova","mode":"title"},
  expect: "Hello World",
  handler: function (args) {
    const t = String(args.text || "");
    const mode = String(args.mode || "upper").toLowerCase();
    if (!t) return "Error: text do.";
    const words = t.toLowerCase().split(/[^a-zA-Z0-9]+/).filter(Boolean);
    switch (mode) {
      case "upper": return t.toUpperCase();
      case "lower": return t.toLowerCase();
      case "title": return t.toLowerCase().replace(/\b\w/g, (c) => c.toUpperCase());
      case "camel": return words.map((w, i) => (i ? w.charAt(0).toUpperCase() + w.slice(1) : w)).join("");
      case "snake": return words.join("_");
      case "kebab": return words.join("-");
      default: return "Error: give mode as one of upper, lower, title, camel, snake or kebab.";
    }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// clean_text — NOVA Powers Library (pre-installed). Text ki extra spaces aur khaali lines saaf karta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "clean_text",
  description: "Cleans the extra spaces and empty lines in text.",
  keywords: ["clean text","extra space hatana","trim text","clean it"],
  argsHint: "text: string",
  sampleArgs: {"text":"  hello   \n\n  world  "},
  expect: "hello",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t.trim()) return "Error: text do.";
    return t.split("\n").map((l) => l.replace(/\s+/g, " ").trim()).filter(Boolean).join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// compound_interest — NOVA Powers Library (pre-installed). Compound interest (chakravriddhi byaj) nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "compound_interest",
  description: "Calculates compound interest.",
  keywords: ["compound interest","chakravriddhi","byaj"],
  argsHint: "principal: number, rate: number (%), years: number",
  sampleArgs: {"principal":10000,"rate":10,"years":2},
  expect: "2,100",
  handler: function (args) {
    const p = Number(args.principal), r = Number(args.rate), t = Number(args.years);
    if ([p, r, t].some(isNaN)) return "Error: principal, rate and years must be numbers.";
    const total = p * Math.pow(1 + r / 100, t);
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    return `Compound Interest: ₹${f(total - p)} | Total amount after ${t} years: ₹${f(total)} (principal ₹${f(p)}, ${r}% per year)`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_angle — NOVA Powers Library (pre-installed). Angle convert karta hai (degree, radian, gradian, turn).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"degree":1,"deg":1,"radian":57.29578,"rad":57.29578,"gradian":0.9,"turn":360};
module.exports = {
  name: "convert_angle",
  description: "Converts angles (degree, radian, gradian, turn).",
  keywords: ["angle convert","degree to radian","radian","kon"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":180,"from":"degree","to":"radian"},
  expect: "3.141",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_area — NOVA Powers Library (pre-installed). Area convert karta hai (sqft, sqm, acre, hectare...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"sqm":1,"sqft":0.092903,"sqkm":1000000,"acre":4046.86,"hectare":10000,"sqinch":0.00064516,"sqyard":0.836127};
module.exports = {
  name: "convert_area",
  description: "Converts area (sqft, sqm, acre, hectare...).",
  keywords: ["area convert","sqft to sqm","acre","hectare","plot size","kshetrafal"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":100,"from":"sqft","to":"sqm"},
  expect: "9.29",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_data — NOVA Powers Library (pre-installed). Data size convert karta hai (KB, MB, GB, TB, bits).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "convert_data",
  description: "Converts data size (KB, MB, GB, TB, bits).",
  keywords: ["data size","mb to gb","gb to mb","storage convert","file size convert"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":1024,"from":"MB","to":"GB"},
  expect: "1 GB",
  handler: function (args) {
    const table = { bit: 0.125, b: 1, byte: 1, kb: 1024, mb: 1024 ** 2, gb: 1024 ** 3, tb: 1024 ** 4, pb: 1024 ** 5 };
    const v = Number(args.value);
    const from = table[String(args.from || "").toLowerCase()], to = table[String(args.to || "").toLowerCase()];
    if (isNaN(v) || from == null || to == null) return "Error: value and units (bit, B, KB, MB, GB, TB, PB) are needed.";
    const out = (v * from) / to;
    return `${v} ${args.from} = ${String(parseFloat(out.toPrecision(6)))} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_energy — NOVA Powers Library (pre-installed). Energy convert karta hai (joule, calorie, kWh, BTU).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"joule":1,"j":1,"kj":1000,"calorie":4.184,"cal":4.184,"kcal":4184,"kwh":3600000,"btu":1055.06};
module.exports = {
  name: "convert_energy",
  description: "Converts energy (joule, calorie, kWh, BTU).",
  keywords: ["energy convert","kwh to calorie","joule","urja"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":1,"from":"kwh","to":"kcal"},
  expect: "860",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_length — NOVA Powers Library (pre-installed). Length/distance convert karta hai (km, mile, metre, feet, inch...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"mm":0.001,"cm":0.01,"m":1,"metre":1,"meter":1,"km":1000,"kilometer":1000,"inch":0.0254,"foot":0.3048,"feet":0.3048,"ft":0.3048,"yard":0.9144,"mile":1609.344};
module.exports = {
  name: "convert_length",
  description: "Converts length/distance (km, mile, metre, feet, inch...).",
  keywords: ["convert length","km to miles","miles to km","feet to metre","inch","distance convert","lambai"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":1,"from":"mile","to":"km"},
  expect: "1.609",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_pressure — NOVA Powers Library (pre-installed). Pressure convert karta hai (bar, psi, atm, pascal).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"pa":1,"pascal":1,"kpa":1000,"bar":100000,"atm":101325,"psi":6894.76,"mmhg":133.322};
module.exports = {
  name: "convert_pressure",
  description: "Converts pressure (bar, psi, atm, pascal).",
  keywords: ["pressure convert","psi to bar","atm","daab","tyre pressure"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":1,"from":"atm","to":"psi"},
  expect: "14.69",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_speed — NOVA Powers Library (pre-installed). Speed convert karta hai (km/h, mph, m/s, knot).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"ms":1,"m/s":1,"kmph":0.277778,"kmh":0.277778,"km/h":0.277778,"mph":0.44704,"knot":0.514444};
module.exports = {
  name: "convert_speed",
  description: "Converts speed (km/h, mph, m/s, knot).",
  keywords: ["speed convert","kmph to mph","mph","raftaar","speed"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":100,"from":"kmph","to":"mph"},
  expect: "62.1",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_temperature — NOVA Powers Library (pre-installed). Temperature convert karta hai (Celsius, Fahrenheit, Kelvin).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "convert_temperature",
  description: "Converts temperature (Celsius, Fahrenheit, Kelvin).",
  keywords: ["temperature convert","celsius to fahrenheit","fahrenheit","taapmaan"],
  argsHint: "value: number, from: 'C'|'F'|'K', to: 'C'|'F'|'K'",
  sampleArgs: {"value":100,"from":"C","to":"F"},
  expect: "212",
  handler: function (args) {
    const v = Number(args.value);
    const from = String(args.from || "").toUpperCase().charAt(0), to = String(args.to || "").toUpperCase().charAt(0);
    if (isNaN(v) || !"CFK".includes(from) || !"CFK".includes(to)) return "Error: value and C/F/K units are needed. Example: 100, from 'C', to 'F'.";
    const c = from === "C" ? v : from === "F" ? (v - 32) * 5 / 9 : v - 273.15;
    const out = to === "C" ? c : to === "F" ? c * 9 / 5 + 32 : c + 273.15;
    const names = { C: "°C Celsius", F: "°F Fahrenheit", K: "K Kelvin" };
    return `${v} ${names[from]} = ${parseFloat(out.toPrecision(6))} ${names[to]}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_time_units — NOVA Powers Library (pre-installed). Time units convert karta hai (second, minute, hour, day, week, year).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"second":1,"minute":60,"hour":3600,"day":86400,"week":604800,"month":2592000,"year":31536000};
module.exports = {
  name: "convert_time_units",
  description: "Converts time units (second, minute, hour, day, week, year).",
  keywords: ["time convert","days to hours","minutes to seconds","samay convert"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":2,"from":"days","to":"hours"},
  expect: "48",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_volume — NOVA Powers Library (pre-installed). Volume convert karta hai (litre, gallon, ml, cup...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"ml":0.001,"litre":1,"liter":1,"l":1,"gallon":3.78541,"quart":0.946353,"pint":0.473176,"cup":0.236588,"tbsp":0.0147868,"tsp":0.00492892,"cubicm":1000};
module.exports = {
  name: "convert_volume",
  description: "Converts volume (litre, gallon, ml, cup...).",
  keywords: ["volume convert","litre to gallon","gallon","ml","aayatan"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":10,"from":"litre","to":"gallon"},
  expect: "2.64",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// convert_weight — NOVA Powers Library (pre-installed). Wajan convert karta hai (kg, pound, gram, ounce...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
const TABLE = {"mg":0.000001,"g":0.001,"gram":0.001,"kg":1,"kilogram":1,"tonne":1000,"lb":0.45359237,"pound":0.45359237,"oz":0.0283495231,"ounce":0.0283495231,"stone":6.35029};
module.exports = {
  name: "convert_weight",
  description: "Converts weight (kg, pound, gram, ounce...).",
  keywords: ["convert weight","kg to pound","pound to kg","gram","wajan","weight convert"],
  argsHint: "value: number, from: unit, to: unit",
  sampleArgs: {"value":1,"from":"kg","to":"lb"},
  expect: "2.204",
  handler: function (args) {
    const v = Number(args.value);
    const norm = (u) => String(u || "").toLowerCase().replace(/s$/, "").trim();
    const from = TABLE[norm(args.from)], to = TABLE[norm(args.to)];
    if (isNaN(v)) return "Error: a numeric value is needed.";
    if (from == null || to == null) return `Error: unit not understood. Units that work: ${Object.keys(TABLE).join(", ")}`;
    const out = (v * from) / to;
    const f = (n) => String(parseFloat(n.toPrecision(6)));
    return `${f(v)} ${args.from} = ${f(out)} ${args.to}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// count_occurrences — NOVA Powers Library (pre-installed). Text me koi shabd kitni baar aaya hai, gin-ta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "count_occurrences",
  description: "Counts how many times a word appears in a text.",
  keywords: ["count occurrences","kitni baar","word frequency one","shabd kitni baar aaya"],
  argsHint: "text: string, word: string",
  sampleArgs: {"text":"ram ram ram shyam","word":"ram"},
  expect: "3 baar",
  handler: function (args) {
    const t = String(args.text || ""), w = String(args.word || "");
    if (!t || !w) return "Error: give both the text and the word.";
    const count = t.split(new RegExp(w.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"), "gi")).length - 1;
    return `'${w}' appears ${count} times in this text.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// countdown_to — NOVA Powers Library (pre-installed). Di gayi tarikh-time tak kitna samay baaki hai (din, ghante, minute) batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "countdown_to",
  description: "Tells how much time is left until a given date-time (days, hours, minutes).",
  keywords: ["countdown","kitna time baaki","time remaining","kab tak"],
  argsHint: "date: 'YYYY-MM-DD' ya ISO datetime",
  sampleArgs: {"date":"2030-01-01"},
  expect: "baaki",
  handler: function (args) {
    const d = parseDateSafe(args.date);
    if (!d) return "Error: date 'YYYY-MM-DD' ya ISO datetime do.";
    let diff = d.getTime() - Date.now();
    if (diff <= 0) return `The time of ${args.date} has arrived / has passed.`;
    const days = Math.floor(diff / 86400000); diff %= 86400000;
    const hrs = Math.floor(diff / 3600000); diff %= 3600000;
    const min = Math.floor(diff / 60000); const sec = Math.floor((diff % 60000) / 1000);
    return `Left until ${args.date}: ${days} days, ${hrs} hours, ${min} minutes, ${sec} seconds.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// crypto_price — NOVA Powers Library (pre-installed). Cryptocurrency ki live keemat deta hai (CoinGecko).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "crypto_price",
  description: "Gives the live price of a cryptocurrency (CoinGecko).",
  keywords: ["crypto price","bitcoin price","ethereum","btc rate","crypto rate"],
  argsHint: "coin: string (bitcoin, ethereum...), currency?: string (usd/inr)",
  sampleArgs: {"coin":"bitcoin","currency":"usd"},
  expect: "Bitcoin",
  handler: async function (args) {
    const coin = String(args.coin || "bitcoin").toLowerCase().trim();
    const cur = String(args.currency || "usd").toLowerCase().trim();
    try {
      const d = await fetchJson(`https://api.coingecko.com/api/v3/simple/price?ids=${encodeURIComponent(coin)}&vs_currencies=${encodeURIComponent(cur)}&include_24hr_change=true`, 10000);
      const row = d && d[coin];
      if (!row || row[cur] == null) return `The price of '${coin}' was not found — give a correct coin id (bitcoin, ethereum, solana, dogecoin...).`;
      const ch = row[`${cur}_24h_change`];
      return `${coin.charAt(0).toUpperCase() + coin.slice(1)} price right now: ${cur.toUpperCase()} ${Number(row[cur]).toLocaleString("en-IN")}${ch != null ? ` (pichhle 24 ghante me ${ch >= 0 ? "+" : ""}${Number(ch).toFixed(2)}%)` : ""}. This is a live rate, not investment advice.`;
    } catch (e) { return `Error: the crypto rate did not arrive (${e.message}) — CoinGecko may be busy or the internet may be slow.`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// days_between — NOVA Powers Library (pre-installed). Do tarikhon ke beech kitne din hain, batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "days_between",
  description: "Tells how many days there are between two dates.",
  keywords: ["days between","difference of days","tarikh antar","how many days between"],
  argsHint: "from: 'YYYY-MM-DD', to: 'YYYY-MM-DD'",
  sampleArgs: {"from":"2026-01-01","to":"2026-01-31"},
  expect: "30 days",
  handler: function (args) {
    const a = parseDateSafe(args.from), b = parseDateSafe(args.to);
    if (!a || !b) return "Error: give from and to in 'YYYY-MM-DD' format.";
    const diff = Math.round(Math.abs(b - a) / 86400000);
    return `There are ${diff} days between ${a.toDateString()} and ${b.toDateString()}.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// days_until — NOVA Powers Library (pre-installed). Aaj se di gayi tarikh tak kitne din baaki hain (countdown).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "days_until",
  description: "How many days are left from today until a given date (countdown).",
  keywords: ["days until","how many days left","countdown days","when is it"],
  argsHint: "date: 'YYYY-MM-DD'",
  sampleArgs: {"date":"2030-01-01"},
  expect: "days left",
  handler: function (args) {
    const d = parseDateSafe(args.date);
    if (!d) return "Error: give the date in 'YYYY-MM-DD' format.";
    const today = new Date(); today.setHours(0, 0, 0, 0);
    const target = new Date(d); target.setHours(0, 0, 0, 0);
    const diff = Math.round((target - today) / 86400000);
    if (diff === 0) return `${args.date} is TODAY itself!`;
    return diff > 0 ? `${args.date} is in ${diff} days.` : `${args.date} was ${Math.abs(diff)} days ago (it has passed).`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// dictionary_meaning — NOVA Powers Library (pre-installed). English shabd ka matlab, pronunciation aur example deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "dictionary_meaning",
  description: "Gives the meaning, pronunciation and an example of an English word.",
  keywords: ["meaning","dictionary","meaning","word meaning","definition"],
  argsHint: "word: string",
  sampleArgs: {"word":"serene"},
  expect: "serene",
  handler: async function (args) {
    const word = String(args.word || "").trim();
    if (!word) return "Error: word do.";
    try {
      let data;
      try {
        data = await fetchJson(`https://api.dictionaryapi.dev/api/v2/entries/en/${encodeURIComponent(word.toLowerCase())}`);
      } catch (firstErr) {
        // Dictionary API kabhi kabhi 502 deti hai — ek retry asal fix hai.
        await new Promise((r) => setTimeout(r, 1500));
        data = await fetchJson(`https://api.dictionaryapi.dev/api/v2/entries/en/${encodeURIComponent(word.toLowerCase())}`);
      }
      const entry = Array.isArray(data) ? data[0] : null;
      if (!entry) return `The meaning of '${word}' was not found in the dictionary.`;
      const parts = [];
      for (const m of (entry.meanings || []).slice(0, 2)) {
        const def = m.definitions && m.definitions[0];
        if (def) parts.push(`${m.partOfSpeech}: ${def.definition}${def.example ? ` (Example: ${def.example})` : ""}`);
      }
      return `${entry.word}${entry.phonetic ? ` (${entry.phonetic})` : ""} — ${parts.join(" | ") || "meaning not found"}`;
    } catch (e) { return `Error: the meaning did not come from the dictionary (${e.message}).`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// discount_calculator — NOVA Powers Library (pre-installed). Discount ke baad ki keemat aur bachat nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "discount_calculator",
  description: "Finds the price after a discount and the saving.",
  keywords: ["discount","sale price","off","bachat","chhoot"],
  argsHint: "price: number, discount_percent: number",
  sampleArgs: {"price":1000,"discount_percent":20},
  expect: "800",
  handler: function (args) {
    const price = Number(args.price), d = Number(args.discount_percent);
    if (isNaN(price) || isNaN(d)) return "Error: price and discount_percent are needed.";
    const save = (price * d) / 100;
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    return `Price after ${d}% discount: ₹${f(price - save)} (saving ₹${f(save)}, original ₹${f(price)})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// electricity_estimate — NOVA Powers Library (pre-installed). Bijli ke units (kWh) se mahine ke bill ka estimate deta hai (slab rates ke saath).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "electricity_estimate",
  description: "Estimates the monthly bill from electricity units (kWh) (with slab rates).",
  keywords: ["electricity bill","bijli bill","units bill","electricity bill"],
  argsHint: "units: number",
  sampleArgs: {"units":250},
  expect: "1,360",
  handler: function (args) {
    const u = Number(args.units);
    if (isNaN(u) || u < 0) return "Error: units (kWh) number do.";
    let cost = 0, rem = u;
    const slabs = [[100, 4.0], [100, 5.5], [Infinity, 7.0]];
    const detail = [];
    for (const [size, rate] of slabs) {
      const take = Math.min(rem, size);
      if (take > 0) { cost += take * rate; detail.push(`${take} units × ₹${rate}`); rem -= take; }
      if (rem <= 0) break;
    }
    const fixed = 60, total = cost + fixed;
    return `Electricity bill estimate (${u} units): ${detail.join(" + ")} = ₹${cost.toLocaleString("en-IN")} + fixed charge ₹${fixed} = total about ₹${total.toLocaleString("en-IN")}. Note: this is an estimate on common slabs; the real rate can differ by state/board.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// emi_calculator — NOVA Powers Library (pre-installed). Loan ki monthly EMI nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "emi_calculator",
  description: "Finds the monthly EMI of a loan.",
  keywords: ["emi","loan","monthly installment","kist"],
  argsHint: "principal: number, annual_rate: number (%), months: number",
  sampleArgs: {"principal":100000,"annual_rate":12,"months":12},
  expect: "8,884",
  handler: function (args) {
    const p = Number(args.principal), months = Number(args.months);
    const r = Number(args.annual_rate) / 1200;
    if ([p, r, months].some(isNaN) || months <= 0) return "Error: give principal, annual_rate and months correctly.";
    const emi = r === 0 ? p / months : (p * r * Math.pow(1 + r, months)) / (Math.pow(1 + r, months) - 1);
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    return `EMI: ₹${f(emi)} har mahine × ${months} mahine | Kul chukana: ₹${f(emi * months)} (byaj ₹${f(emi * months - p)})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// exchange_rate — NOVA Powers Library (pre-installed). Currency exchange rate deta hai (USD se INR waghera, live).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "exchange_rate",
  description: "Gives currency exchange rates (USD to INR etc., live).",
  keywords: ["exchange rate","dollar rate","usd to inr","currency convert live","dollar rate"],
  argsHint: "from: string (USD), to: string (INR), amount?: number",
  sampleArgs: {"from":"USD","to":"INR","amount":1},
  expect: "INR",
  handler: async function (args) {
    const from = String(args.from || "USD").toUpperCase(), to = String(args.to || "INR").toUpperCase();
    const amount = Number(args.amount) || 1;
    try {
      const d = await fetchJson(`https://open.er-api.com/v6/latest/${from}`, 10000);
      const rate = d && d.rates && d.rates[to];
      if (!rate) return `The rate from ${from} to ${to} was not found — check the currency code (USD, INR, EUR...).`;
      return `${amount} ${from} = ${(amount * rate).toLocaleString("en-IN", { maximumFractionDigits: 2 })} ${to} (live rate: 1 ${from} = ${rate} ${to})`;
    } catch (e) { return `Error: the exchange rate did not arrive (${e.message}).`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// expression_calculator — NOVA Powers Library (pre-installed). Poora maths expression hisaab karta hai (brackets, + − × ÷, power) — surakshit parser se.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "expression_calculator",
  description: "Calculates a full maths expression (brackets, + − × ÷, power) — with a safe parser.",
  keywords: ["calculate","calculate","calculator","expression","do maths"],
  argsHint: "expression: string, e.g. '2 + 3 * (4 - 1)'",
  sampleArgs: {"expression":"2 + 3 * (4 - 1)"},
  expect: "= 11",
  handler: function (args) {
    const src = String(args.expression || "").replace(/×/g, "*").replace(/÷/g, "/").replace(/\^/g, "**");
    if (!src.trim() || /[^0-9+\-*/().\s%]/.test(src.replace("**", ""))) return "Error: in an expression only numbers, + - * / % ** and brackets work.";
    let pos = 0;
    const skipWs = () => { while (src[pos] === " ") pos++; };
    const eat = (ch) => { skipWs(); if (src[pos] === ch) { pos++; return true; } return false; };
    function parseExpr() { let v = parseTerm(); for (;;) { skipWs(); if (eat("+")) v += parseTerm(); else if (eat("-")) v -= parseTerm(); else return v; } }
    function parseTerm() { let v = parseFactor(); for (;;) { skipWs(); if (src.startsWith("**", pos)) { pos += 2; v = Math.pow(v, parseFactor()); } else if (eat("*")) v *= parseFactor(); else if (eat("/")) v /= parseFactor(); else if (eat("%")) v %= parseFactor(); else return v; } }
    function parseFactor() {
      skipWs();
      if (eat("(")) { const v = parseExpr(); skipWs(); eat(")"); return v; }
      if (eat("-")) return -parseFactor();
      if (eat("+")) return parseFactor();
      skipWs();
      let num = "";
      while (pos < src.length && /[0-9.]/.test(src[pos])) num += src[pos++];
      if (!num) throw new Error("number expected");
      return parseFloat(num);
    }
    try {
      const val = parseExpr();
      skipWs();
      if (pos < src.length) return "Error: the expression was parsed only halfway — check the brackets.";
      return `${args.expression} = ${parseFloat(val.toPrecision(10))}`;
    } catch (e) { return `Error: the expression was not understood (${e.message}).`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// extract_hashtags — NOVA Powers Library (pre-installed). Text/caption me se saare hashtags alag nikaal deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "extract_hashtags",
  description: "Extracts all the hashtags from a text/caption.",
  keywords: ["extract hashtags","hashtag nikaalo","hashtags from caption"],
  argsHint: "text: string",
  sampleArgs: {"text":"hello #ai #jarvis world #tech"},
  expect: "#ai",
  handler: function (args) {
    const t = String(args.text || "");
    const tags = t.match(/#[\p{L}0-9_]+/gu) || [];
    return tags.length ? `${tags.length} hashtags found: ${tags.join(" ")}` : "No hashtag was found in this text.";
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// factorial — NOVA Powers Library (pre-installed). Number ka factorial (n!) nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "factorial",
  description: "Finds the factorial (n!) of a number.",
  keywords: ["factorial"],
  argsHint: "n: number (0-170)",
  sampleArgs: {"n":6},
  expect: "720",
  handler: function (args) {
    const n = Number(args.n);
    if (!Number.isInteger(n) || n < 0 || n > 170) return "Error: n must be a whole number between 0 and 170.";
    let r = 1; for (let i = 2; i <= n; i++) r *= i;
    return `${n}! = ${r}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// fancy_text — NOVA Powers Library (pre-installed). Saadhe text ko fancy Unicode styles me badalta hai (Bold, Italic, Mono, Fullwidth) — titles ke liye.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "fancy_text",
  description: "Converts plain text into fancy Unicode styles (Bold, Italic, Mono, Fullwidth) — for titles.",
  keywords: ["fancy text","stylish text","bold text generator","unicode text"],
  argsHint: "text: string",
  sampleArgs: {"text":"JARVIS"},
  expect: "",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t) return "Error: text do.";
    const shift = (s, A, a, d) => [...s].map((c) => {
      if (c >= "A" && c <= "Z") return String.fromCodePoint(A + c.charCodeAt(0) - 65);
      if (c >= "a" && c <= "z") return String.fromCodePoint(a + c.charCodeAt(0) - 97);
      if (d && c >= "0" && c <= "9") return String.fromCodePoint(d + c.charCodeAt(0) - 48);
      return c;
    }).join("");
    const bold = shift(t, 0x1D400, 0x1D41A, 0x1D7CE);
    const italic = shift(t, 0x1D434, 0x1D44E, null).replace(/\u{1D455}/gu, "ℎ");
    const mono = shift(t, 0x1D670, 0x1D68A, 0x1D7F6);
    const wide = [...t].map((c) => { const code = c.charCodeAt(0); return code >= 33 && code <= 126 ? String.fromCharCode(code + 0xFEE0) : c; }).join("");
    return `Fancy styles:\nBold: ${bold}\nItalic: ${italic}\nMono: ${mono}\nFullwidth: ${wide}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// fuel_cost — NOVA Powers Library (pre-installed). Trip ke liye petrol/diesel ka kharcha aur fuel ki matra nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "fuel_cost",
  description: "Finds the petrol/diesel cost and the fuel quantity for a trip.",
  keywords: ["fuel cost","petrol kharcha","trip fuel","petrol kitna lagega"],
  argsHint: "distance_km: number, mileage: number (km/litre), fuel_price: number (₹/litre)",
  sampleArgs: {"distance_km":100,"mileage":20,"fuel_price":105},
  expect: "525",
  handler: function (args) {
    const d = Number(args.distance_km), m = Number(args.mileage), p = Number(args.fuel_price);
    if (!d || !m || !p) return "Error: give distance_km, mileage and fuel_price.";
    const litres = d / m;
    return `Fuel for ${d} km: ${litres.toFixed(2)} litres (mileage ${m} km/l) | Cost: ₹${(litres * p).toLocaleString("en-IN", { maximumFractionDigits: 0 })} (at ₹${p}/litre)`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// gcd_lcm — NOVA Powers Library (pre-installed). Do numbers ka GCD (sabse bada common divisor) aur LCM nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "gcd_lcm",
  description: "Finds the GCD (greatest common divisor) and LCM of two numbers.",
  keywords: ["gcd","lcm","hcf","divisor"],
  argsHint: "a: number, b: number",
  sampleArgs: {"a":12,"b":18},
  expect: "36",
  handler: function (args) {
    let a = Math.abs(Math.trunc(Number(args.a))), b = Math.abs(Math.trunc(Number(args.b)));
    if (!a || !b) return "Error: a and b must be non-zero whole numbers.";
    const x = a, y = b;
    while (b) { const t = b; b = a % b; a = t; }
    const gcd = a, lcm = (x * y) / gcd;
    return `GCD of ${x} and ${y} = ${gcd}, LCM = ${lcm}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// github_user_info — NOVA Powers Library (pre-installed). GitHub user ki public jaankari deta hai (repos, followers...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "github_user_info",
  description: "Gives a GitHub user's public information (repos, followers...).",
  keywords: ["github user","github profile","github jankari"],
  argsHint: "username: string",
  sampleArgs: {"username":"torvalds"},
  expect: "torvalds",
  handler: async function (args) {
    const u = String(args.username || "").trim();
    if (!u) return "Error: GitHub username do.";
    try {
      const d = await fetchJson(`https://api.github.com/users/${encodeURIComponent(u)}`, 10000);
      if (!d || !d.login) return `No GitHub user named '${u}' was found.`;
      return `GitHub: ${d.login}${d.name ? ` (${d.name})` : ""} — Public repos: ${d.public_repos}, Followers: ${d.followers}, Following: ${d.following}${d.company ? `, Company: ${d.company}` : ""}${d.location ? `, Location: ${d.location}` : ""} | Profile: ${d.html_url}`;
    } catch (e) { return `Error: the GitHub information did not arrive (${e.message}).`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// gst_calculator — NOVA Powers Library (pre-installed). GST jodta hai (add) ya inclusive keemat me se GST alag karta hai (remove).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "gst_calculator",
  description: "Adds GST or separates GST from an inclusive price (remove).",
  keywords: ["gst","tax","inclusive","exclusive"],
  argsHint: "amount: number, gst_percent: number, mode: 'add'|'remove'",
  sampleArgs: {"amount":1000,"gst_percent":18,"mode":"add"},
  expect: "1,180",
  handler: function (args) {
    const amt = Number(args.amount), g = Number(args.gst_percent);
    if (isNaN(amt) || isNaN(g)) return "Error: amount and gst_percent are needed.";
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    if (String(args.mode || "add").toLowerCase() === "remove") {
      const base = amt / (1 + g / 100);
      return `In ₹${f(amt)} (including GST), the real price is ₹${f(base)} + GST ₹${f(amt - base)} (${g}%)`;
    }
    const gst = (amt * g) / 100;
    return `₹${f(amt)} + ${g}% GST (₹${f(gst)}) = ₹${f(amt + gst)}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// hashtag_pack — NOVA Powers Library (pre-installed). Topic dekh kar ready-made hashtags ka pack deta hai (editing, AI, tech, motivation...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "hashtag_pack",
  description: "Gives a ready-made hashtag pack by topic (editing, AI, tech, motivation...).",
  keywords: ["hashtags","hashtag pack","reel hashtags","video hashtags"],
  argsHint: "topic: string",
  sampleArgs: {"topic":"capcut editing"},
  expect: "#CapCut",
  handler: function (args) {
    const t = String(args.topic || "").toLowerCase();
    const BANKS = [
      { keys: ["capcut", "editing", "edit", "alight", "premiere", "vn "], tags: ["#CapCut", "#VideoEditing", "#CapCutTutorial", "#EditingTips", "#ReelsEditing", "#VideoEditor", "#ContentCreator", "#EditKaro", "#TrendingReels", "#ViralReels"] },
      { keys: ["ai", "jarvis", "chatgpt", "automation", "python"], tags: ["#AI", "#ArtificialIntelligence", "#JarvisAI", "#AITools", "#Python", "#Automation", "#TechIndia", "#AIReels", "#FutureTech", "#MachineLearning"] },
      { keys: ["tech", "gadget", "phone", "computer", "coding"], tags: ["#Tech", "#Technology", "#TechTips", "#Gadgets", "#Coding", "#Developer", "#TechReels", "#Innovation", "#Smartphone", "#TechNews"] },
      { keys: ["motivat", "success", "hustle", "life"], tags: ["#Motivation", "#Success", "#Hustle", "#NeverGiveUp", "#MotivationalReels", "#SelfGrowth", "#Mindset", "#DailyMotivation", "#Inspiration", "#Goals"] },
      { keys: ["funny", "comedy", "meme"], tags: ["#Comedy", "#Funny", "#FunnyReels", "#ComedyVideo", "#Meme", "#HasnaManaHai", "#FunnyVideo", "#Laugh", "#Entertainment", "#Viral"] },
      { keys: ["fitness", "gym", "workout", "yoga"], tags: ["#Fitness", "#Gym", "#Workout", "#FitnessMotivation", "#GymLife", "#HealthyLifestyle", "#FitIndia", "#Bodybuilding", "#Yoga", "#TrainHard"] },
      { keys: ["food", "recipe", "cooking", "khana"], tags: ["#Food", "#Foodie", "#Recipe", "#Cooking", "#FoodReels", "#IndianFood", "#Yummy", "#FoodLover", "#HomeCooking", "#Tasty"] },
      { keys: ["travel", "vlog", "trip", "ghumna"], tags: ["#Travel", "#TravelIndia", "#Vlog", "#TravelReels", "#Wanderlust", "#TravelGram", "#Explore", "#IncredibleIndia", "#Trip", "#Adventure"] },
      { keys: ["game", "gaming", "bgmi", "freefire"], tags: ["#Gaming", "#Gamer", "#BGMI", "#GamingCommunity", "#Esports", "#GamePlay", "#ProPlayer", "#GamingReels", "#IndiaGaming", "#LevelUp"] },
      { keys: ["study", "exam", "padhai", "student"], tags: ["#Study", "#StudyMotivation", "#StudentLife", "#ExamPrep", "#StudyGram", "#Education", "#Padhai", "#Students", "#StudyTips", "#UPSC"] },
    ];
    const bank = BANKS.find((b) => b.keys.some((k) => t.includes(k)));
    const tags = bank ? bank.tags : ["#Creator", "#ViralReels", "#Trending", "#Reels", "#ContentCreator", "#Explore", "#NewVideo", "#India", "#DailyPost", "#TrendingNow"];
    return `Hashtag pack for '${args.topic}' (${tags.length}):\n${tags.join(" ")}\nTip: 8-12 hashtags in a caption are enough; do not paste them all at once.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// hook_titles — NOVA Powers Library (pre-installed). Topic par YouTube/Reels ke liye catchy title ideas (hooks) banata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "hook_titles",
  description: "Creates catchy title ideas (hooks) for YouTube/Reels on a topic.",
  keywords: ["title ideas","video title","hook title","youtube title","catchy title"],
  argsHint: "topic: string",
  sampleArgs: {"topic":"JARVIS AI"},
  expect: "1.",
  handler: function (args) {
    const topic = String(args.topic || "").trim();
    if (!topic) return "Error: topic do.";
    const T = topic.toUpperCase();
    const titles = [
      `I Built ${topic} and It Changed Everything! 😱`,
      `${T} — Full Tutorial in Hindi (Step by Step)`,
      `Nobody Tells You This About ${topic}!`,
      `${topic} in 5 Minutes — Beginner to Pro`,
      `I Tried ${topic} for 7 Days — Honest Result`,
      `${T} vs Reality — What Is the Truth?`,
    ];
    return `Title ideas for '${topic}':\n` + titles.map((x, i) => `${i + 1}. ${x}`).join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// inspirational_quote — NOVA Powers Library (pre-installed). Ek inspirational quote laata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "inspirational_quote",
  description: "Brings an inspirational quote.",
  keywords: ["quote","inspirational","motivation quote","suvichaar"],
  argsHint: "",
  sampleArgs: {},
  expect: "—",
  handler: async function (args) {
    try {
      const d = await fetchJson("https://dummyjson.com/quotes/random", 8000);
      if (d && d.quote) return `"${d.quote}" — ${d.author}`;
    } catch (e) { return `Error: the quote did not arrive (${e.message}).`; }
    return "Error: the quote service is not responding right now.";
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// leap_year_check — NOVA Powers Library (pre-installed). Batata hai koi saal leap year hai ya nahi.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "leap_year_check",
  description: "Tells whether a year is a leap year or not.",
  keywords: ["leap year","leap saal"],
  argsHint: "year: number",
  sampleArgs: {"year":2028},
  expect: "is it a leap year",
  handler: function (args) {
    const y = Math.trunc(Number(args.year));
    if (!y) return "Error: year number do.";
    const leap = (y % 4 === 0 && y % 100 !== 0) || y % 400 === 0;
    return leap ? `Yes, ${y} is a leap year — February will have 29 days (366 days in the year).` : `No, ${y} is not a leap year — February has 28 days (365 days in the year).`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// lorem_ipsum — NOVA Powers Library (pre-installed). Dummy/placeholder paragraphs (Lorem Ipsum) banata hai design ke liye.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "lorem_ipsum",
  description: "Creates dummy/placeholder paragraphs (Lorem Ipsum) for design.",
  keywords: ["lorem ipsum","dummy text","placeholder text"],
  argsHint: "paragraphs?: number",
  sampleArgs: {"paragraphs":2},
  expect: "Lorem ipsum",
  handler: function (args) {
    const bank = [
      "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua.",
      "Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat.",
      "Duis aute irure dolor in reprehenderit in voluptate velit esse cillum dolore eu fugiat nulla pariatur.",
      "Excepteur sint occaecat cupidatat non proident, sunt in culpa qui officia deserunt mollit anim id est laborum.",
      "Sed ut perspiciatis unde omnis iste natus error sit voluptatem accusantium doloremque laudantium, totam rem aperiam.",
    ];
    const n = Math.min(10, Math.max(1, Math.trunc(Number(args.paragraphs) || 1)));
    return Array.from({ length: n }, (_, i) => bank[i % bank.length]).join("\n\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// make_slug — NOVA Powers Library (pre-installed). Text ko URL-friendly slug banata hai (blog/video URL ke liye).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "make_slug",
  description: "Converts text into a URL-friendly slug (for blog/video URLs).",
  keywords: ["slug","url slug","permalink"],
  argsHint: "text: string",
  sampleArgs: {"text":"How to Create JARVIS AI!"},
  expect: "how-to-create-jarvis-ai",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t.trim()) return "Error: text do.";
    return t.toLowerCase().normalize("NFKD").replace(/[\u0300-\u036f]/g, "").replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// mood_emojis — NOVA Powers Library (pre-installed). Mood ke hisaab se emojis ka set deta hai (caption/title me lagane ke liye).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "mood_emojis",
  description: "Gives a set of emojis by mood (to put in a caption/title).",
  keywords: ["emoji","emojis","mood emoji","happy emojis"],
  argsHint: "mood: string (happy, love, sad, cool, motivation, editing, ai, night, celebration, angry)",
  sampleArgs: {"mood":"happy"},
  expect: "Emojis",
  handler: function (args) {
    const MAP = { happy: "😊 😄 ✨ 🌟 💛", love: "❤️ 💕 😍 💖 🌹", sad: "😢 💔 🌧️ 🥺 😔", cool: "😎 🔥 💯 👑 ⚡", motivation: "🔥 💪 🚀 🏆 ⚡", editing: "🎬 ✂️ 🎥 💻 🎨", ai: "🤖 🧠 ⚡ 🌐 🔮", night: "🌙 ⭐ 😴 🌃 🦉", celebration: "🎉 🥳 🎊 🎈 🍾", angry: "😡 🔥 💢 😤 🌋", fire: "🔥 🔥 🚀 💥 ⚡" };
    const mood = String(args.mood || "happy").toLowerCase();
    const set = MAP[mood];
    if (!set) return `Error: mood '${args.mood}' was not found. These moods exist: ${Object.keys(MAP).join(", ")}`;
    return `Emojis (${mood}): ${set}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// morse_code — NOVA Powers Library (pre-installed). Text ko Morse code me badalta hai ya Morse ko text me.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "morse_code",
  description: "Converts text into Morse code or Morse into text.",
  keywords: ["morse","morse code","sos code","dot dash"],
  argsHint: "text: string, mode: 'encode'|'decode'",
  sampleArgs: {"text":"SOS","mode":"encode"},
  expect: "... --- ...",
  handler: function (args) {
    const MAP = { A: ".-", B: "-...", C: "-.-.", D: "-..", E: ".", F: "..-.", G: "--.", H: "....", I: "..", J: ".---", K: "-.-", L: ".-..", M: "--", N: "-.", O: "---", P: ".--.", Q: "--.-", R: ".-.", S: "...", T: "-", U: "..-", V: "...-", W: ".--", X: "-..-", Y: "-.--", Z: "--..", 0: "-----", 1: ".----", 2: "..---", 3: "...--", 4: "....-", 5: ".....", 6: "-....", 7: "--...", 8: "---..", 9: "----.", ".": ".-.-.-", ",": "--..--", "?": "..--..", " ": "/" };
    const t = String(args.text || "");
    if (!t.trim()) return "Error: text do.";
    if (String(args.mode || "encode").toLowerCase() === "decode") {
      const REV = Object.fromEntries(Object.entries(MAP).map(([k, v]) => [v, k]));
      return t.trim().split(/\s+/).map((code) => REV[code] || "?").join("");
    }
    return [...t.toUpperCase()].map((c) => MAP[c] || "").filter(Boolean).join(" ");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// multiply_numbers — NOVA Powers Library (pre-installed). Numbers ki list ka guna (product) nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "multiply_numbers",
  description: "Finds the product (multiplication) of a list of numbers.",
  keywords: ["multiply","product","guna","times"],
  argsHint: "numbers: number[]",
  sampleArgs: {"numbers":[2,3,4]},
  expect: "24",
  handler: function (args) {
    const nums = Array.isArray(args.numbers) ? args.numbers.map(Number) : String(args.numbers || "").split(/[,\s]+/).filter(Boolean).map(Number);
    if (!nums.length || nums.some(isNaN)) return "Error: give a proper list of numbers.";
    const prod = nums.reduce((a, b) => a * b, 1);
    return `Guna (product): ${nums.join(" × ")} = ${parseFloat(prod.toPrecision(10))}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// number_base_converter — NOVA Powers Library (pre-installed). Number ko binary/octal/decimal/hex ke beech convert karta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "number_base_converter",
  description: "Converts a number between binary/octal/decimal/hex.",
  keywords: ["binary convert","hex convert","base converter","decimal to binary","hexadecimal"],
  argsHint: "value: string, from_base: number, to_base: number",
  sampleArgs: {"value":"255","from_base":10,"to_base":16},
  expect: "FF",
  handler: function (args) {
    const from = Number(args.from_base), to = Number(args.to_base);
    if (![2, 8, 10, 16].includes(from) || ![2, 8, 10, 16].includes(to)) return "Error: give the bases as one of 2, 8, 10 or 16.";
    const dec = parseInt(String(args.value || ""), from);
    if (isNaN(dec)) return `Error: '${args.value}' is not a valid number in base ${from}.`;
    return `${args.value} (base ${from}) = ${dec.toString(to).toUpperCase()} (base ${to})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// number_to_words — NOVA Powers Library (pre-installed). Number ko English shabdon me likhta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "number_to_words",
  description: "Writes a number in English words.",
  keywords: ["number to words","write in words","number in words","in words"],
  argsHint: "n: number",
  sampleArgs: {"n":1234},
  expect: "thousand",
  handler: function (args) {
    const n = Math.trunc(Number(args.n));
    if (isNaN(n) || Math.abs(n) > 999999999) return "Error: number do (99 karod tak).";
    const ONES = ["zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"];
    const TENS = ["", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"];
    const two = (x) => (x < 20 ? ONES[x] : TENS[Math.floor(x / 10)] + (x % 10 ? "-" + ONES[x % 10] : ""));
    const three = (x) => (Math.floor(x / 100) ? ONES[Math.floor(x / 100)] + " hundred" + (x % 100 ? " " + two(x % 100) : "") : two(x));
    if (n === 0) return "0 = zero";
    const neg = n < 0; let m = Math.abs(n);
    const parts = [];
    const crore = Math.floor(m / 10000000); m %= 10000000;
    const lakh = Math.floor(m / 100000); m %= 100000;
    const thou = Math.floor(m / 1000); m %= 1000;
    if (crore) parts.push(two(crore) + " crore");
    if (lakh) parts.push(two(lakh) + " lakh");
    if (thou) parts.push(two(thou) + " thousand");
    if (m) parts.push(three(m));
    return `${args.n} = ${neg ? "minus " : ""}${parts.join(" ")}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// paint_estimate — NOVA Powers Library (pre-installed). Kamre ki diwaron ke liye kitna paint lagega estimate deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "paint_estimate",
  description: "Estimates how much paint will be needed for a room's walls.",
  keywords: ["paint estimate","paint kitna lagega","kamra paint","diwar paint"],
  argsHint: "length_ft: number, width_ft: number, height_ft: number, coats?: number",
  sampleArgs: {"length_ft":12,"width_ft":10,"height_ft":10,"coats":2},
  expect: "litre",
  handler: function (args) {
    const L = Number(args.length_ft), W = Number(args.width_ft), H = Number(args.height_ft);
    const coats = Math.max(1, Math.trunc(Number(args.coats) || 2));
    if (!L || !W || !H) return "Error: give length_ft, width_ft and height_ft.";
    const wallArea = 2 * (L + W) * H;
    const litres = (wallArea * coats) / 120;
    return `Wall area: ${wallArea} sq ft | Paint: about ${litres.toFixed(1)} litres (${coats} coats, at ~120 sq ft/litre coverage). Primer will be extra, and subtracting the area of doors/windows will reduce it a little.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// palindrome_check — NOVA Powers Library (pre-installed). Batata hai text palindrome hai ya nahi (aage-peeche ek jaisa).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "palindrome_check",
  description: "Tells whether a text is a palindrome or not (the same forwards and backwards).",
  keywords: ["palindrome","palindrome check"],
  argsHint: "text: string",
  sampleArgs: {"text":"Madam"},
  expect: "is it a palindrome",
  handler: function (args) {
    const raw = String(args.text || "");
    const clean = raw.toLowerCase().replace(/[^a-z0-9]/g, "");
    if (!clean) return "Error: text do.";
    const rev = [...clean].reverse().join("");
    return clean === rev ? `Yes, '${raw}' is a palindrome — it reads the same from the front and from the back.` : `No, '${raw}' is not a palindrome (reverse: ${[...raw].reverse().join("")}).`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// password_strength — NOVA Powers Library (pre-installed). Password ki mazbooti check karke score aur salah deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "password_strength",
  description: "Checks a password's strength and gives a score and advice.",
  keywords: ["password strength","password check","password kitna strong"],
  argsHint: "password: string",
  sampleArgs: {"password":"Frid@y2026!"},
  expect: "Score",
  handler: function (args) {
    const p = String(args.password || "");
    if (!p) return "Error: give a password to check.";
    let score = 0; const tips = [];
    if (p.length >= 8) score++; else tips.push("keep at least 8 characters");
    if (p.length >= 12) score++;
    if (/[a-z]/.test(p) && /[A-Z]/.test(p)) score++; else tips.push("chhote + bade akshar milao");
    if (/\d/.test(p)) score++; else tips.push("number jodo");
    if (/[^A-Za-z0-9]/.test(p)) score++; else tips.push("symbol jodo (!@#$...)");
    const label = ["Very weak", "Kamzor", "So-so", "Achha", "Mazboot", "Very strong"][score];
    return `Password Strength — Score: ${score}/5 (${label}), length ${p.length}.${tips.length ? " Advice: " + tips.join("; ") + "." : " No major shortcoming."}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// percentage_change — NOVA Powers Library (pre-installed). Do values ke beech percentage badlaav (increase/decrease) batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "percentage_change",
  description: "Tells the percentage change (increase/decrease) between two values.",
  keywords: ["percentage change","increase","decrease","growth","badlaav"],
  argsHint: "from: number, to: number",
  sampleArgs: {"from":50,"to":75},
  expect: "+50",
  handler: function (args) {
    const a = Number(args.from), b = Number(args.to);
    if (isNaN(a) || isNaN(b) || a === 0) return "Error: from (not 0) and to must be numbers.";
    const ch = ((b - a) / Math.abs(a)) * 100;
    return `From ${a} to ${b}: ${ch >= 0 ? "+" : ""}${parseFloat(ch.toPrecision(6))}% (${ch >= 0 ? "increase" : "decrease"}, difference ${parseFloat((b - a).toPrecision(10))})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// percentage_of — NOVA Powers Library (pre-installed). Kisi value ka percentage nikaalta hai (X% of Y).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "percentage_of",
  description: "Finds the percentage of a value (X% of Y).",
  keywords: ["percent","percentage","of","pratishat"],
  argsHint: "percent: number, value: number",
  sampleArgs: {"percent":25,"value":800},
  expect: "200",
  handler: function (args) {
    const p = Number(args.percent), v = Number(args.value);
    if (isNaN(p) || isNaN(v)) return "Error: percent and value must both be numbers.";
    return `${p}% of ${v} = ${parseFloat(((p / 100) * v).toPrecision(10))}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// pomodoro_timer — NOVA Powers Library (pre-installed). Pomodoro focus timer set karta hai — time pura hone par NOVA khud bolkar yaad dilayegi (reminder engine se).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "pomodoro_timer",
  description: "Sets a Pomodoro focus timer — when the time is up, Lyra herself will announce it (through the reminder engine).",
  keywords: ["pomodoro","focus timer","25 minute timer","padhai timer"],
  argsHint: "minutes?: number, label?: string",
  sampleArgs: {"minutes":25,"label":"test"},
  expect: "Pomodoro",
  handler: function (args, ctx) {
    const minutes = Math.min(240, Math.max(1, Number(args.minutes) || 25));
    const label = String(args.label || "focus time").trim();
    if (ctx && typeof ctx.setReminder === "function") {
      const r = ctx.setReminder(`Pomodoro khatam — ${label}. Ab chhota sa break lo!`, minutes);
      return `Pomodoro set: ${minutes} minutes (${label}) — id ${r.id}. As soon as the time is up, I will announce it myself.`;
    }
    return `Pomodoro: a timer of ${minutes} minutes (${label}) — the reminder engine is not connected right now, so ask Lyra to set it by saying set_reminder: '${label} — pomodoro over', ${minutes} minutes.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// power_and_root — NOVA Powers Library (pre-installed). Number ka square, cube, square-root aur cube-root (ya di gayi power) nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "power_and_root",
  description: "Finds a number's square, cube, square-root and cube-root (or a given power).",
  keywords: ["square","cube","root","power","sqrt","varg"],
  argsHint: "value: number, power?: number",
  sampleArgs: {"value":16},
  expect: "256",
  handler: function (args) {
    const v = Number(args.value);
    if (isNaN(v)) return "Error: a numeric value is needed.";
    const f = (n) => parseFloat(n.toPrecision(8));
    let out = `Square of ${v} = ${f(v * v)}, cube = ${f(v ** 3)}`;
    if (v >= 0) out += `, square root = ${f(Math.sqrt(v))}`;
    out += `, cube root = ${f(Math.cbrt(v))}`;
    if (args.power != null && !isNaN(Number(args.power))) out += ` | ${v}^${args.power} = ${f(v ** Number(args.power))}`;
    return out;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// prime_check — NOVA Powers Library (pre-installed). Batata hai number prime hai ya nahi; composite ho to factors bhi.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "prime_check",
  description: "Tells whether a number is prime or not; if it is composite, its factors too.",
  keywords: ["prime","prime number","abhajya"],
  argsHint: "n: number",
  sampleArgs: {"n":29},
  expect: "prime",
  handler: function (args) {
    const n = Math.trunc(Number(args.n));
    if (!Number.isInteger(n) || n < 2) return "Error: 2 ya usse bada poora number do.";
    const factors = [];
    let m = n;
    for (let p = 2; p * p <= m; p++) { while (m % p === 0) { factors.push(p); m /= p; } }
    if (m > 1) factors.push(m);
    if (factors.length === 1) return `${n} is a prime number (divisible only by 1 and itself).`;
    return `${n} is not prime. Factors: ${factors.join(" × ")} = ${n}.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// qr_code_link — NOVA Powers Library (pre-installed). Kisi text/URL ke QR code ki image link banata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "qr_code_link",
  description: "Creates an image link for a QR code of a text/URL.",
  keywords: ["qr code","make a QR","qr link"],
  argsHint: "text: string",
  sampleArgs: {"text":"https://youtube.com"},
  expect: "api.qrserver.com",
  handler: function (args) {
    const t = String(args.text || "").trim();
    if (!t) return "Error: give text or a URL for the QR.";
    return `QR code is ready — image link: https://api.qrserver.com/v1/create-qr-code/?size=300x300&data=${encodeURIComponent(t)} (open it in the browser, save the image). Content: ${t}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// quadratic_solver — NOVA Powers Library (pre-installed). Quadratic equation (ax² + bx + c = 0) ke roots nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "quadratic_solver",
  description: "Finds the roots of a quadratic equation (ax² + bx + c = 0).",
  keywords: ["quadratic","equation roots","ax2 bx c","roots nikaalo"],
  argsHint: "a: number, b: number, c: number",
  sampleArgs: {"a":1,"b":-3,"c":2},
  expect: "x1 = 2",
  handler: function (args) {
    const a = Number(args.a), b = Number(args.b), c = Number(args.c);
    if (!a || [a, b, c].some(isNaN)) return "Error: give a (not 0), b and c as numbers.";
    const d = b * b - 4 * a * c;
    const f = (n) => parseFloat(n.toPrecision(8));
    if (d < 0) return `Discriminant ${f(d)} is negative — there are no real (real) roots; the roots will be complex.`;
    const x1 = (-b + Math.sqrt(d)) / (2 * a), x2 = (-b - Math.sqrt(d)) / (2 * a);
    return `Roots of ${a}x² + ${b}x + ${c} = 0: x1 = ${f(x1)}, x2 = ${f(x2)}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// random_joke — NOVA Powers Library (pre-installed). Ek saaf-suthra random joke sunata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "random_joke",
  description: "Tells a clean random joke.",
  keywords: ["joke","tell a joke","hasao","funny"],
  argsHint: "",
  sampleArgs: {},
  expect: "Joke:",
  handler: async function (args) {
    try {
      const d = await fetchJson("https://official-joke-api.appspot.com/random_joke", 8000);
      if (d && d.setup) return `Joke: ${d.setup} — ${d.punchline}`;
      throw new Error("empty");
    } catch {}
    try {
      const d2 = await fetchJson("https://icanhazdadjoke.com/", 8000);
      if (d2 && d2.joke) return `Joke: ${d2.joke}`;
    } catch (e) { return `Error: the joke did not arrive (${e.message}) — the internet seems slow.`; }
    return "Error: the joke service is not responding right now.";
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// reading_time — NOVA Powers Library (pre-installed). Text ko padhne aur bolne me kitna time lagega, estimate deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "reading_time",
  description: "Estimates how much time a text will take to read and to speak.",
  keywords: ["reading time","speaking time","script duration","kitna time lagega"],
  argsHint: "text: string",
  sampleArgs: {"text":"This is a small test text written to find the reading time, and it has some words in it."},
  expect: "Reading time",
  handler: function (args) {
    const t = String(args.text || "");
    const words = t.trim() ? t.trim().split(/\s+/).length : 0;
    if (!words) return "Error: text do.";
    const readMin = words / 200, speakMin = words / 130;
    const fmt = (m) => (m < 1 ? `${Math.max(1, Math.round(m * 60))} seconds` : `${m.toFixed(1)} minutes`);
    return `Reading time: ~${fmt(readMin)} (${words} words @200 wpm) | Speaking: ~${fmt(speakMin)} (@130 wpm)`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// recipe_scaler — NOVA Powers Library (pre-installed). Recipe ki matra ko factor se badha/ghatakar nayi matrayein deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "recipe_scaler",
  description: "Scales a recipe's quantities up or down by a factor and gives the new quantities.",
  keywords: ["recipe scaler","recipe badhao","double recipe","matra badlo"],
  argsHint: "text: string (e.g. '200g flour, 2 eggs'), factor: number",
  sampleArgs: {"text":"200g flour, 2 eggs, 100ml milk","factor":2},
  expect: "400g",
  handler: function (args) {
    const t = String(args.text || "");
    const f = Number(args.factor);
    if (!t || !f) return "Error: give the recipe text and a factor (2 = double).";
    const scaled = t.replace(/(\d+(?:\.\d+)?)(\s*(?:g|kg|ml|l|cups?|tbsp|tsp|pcs?|pinch)?)/gi, (m, num, unit) => {
      const v = parseFloat(num) * f;
      return `${parseFloat(v.toFixed(2))}${unit}`;
    });
    return `Recipe × ${f}:\n${scaled}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// reverse_text — NOVA Powers Library (pre-installed). Text ko ulta (reverse) kar deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "reverse_text",
  description: "Reverses a text.",
  keywords: ["reverse text","ulta text","backwards"],
  argsHint: "text: string",
  sampleArgs: {"text":"NOVA"},
  expect: "YADIRF",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t) return "Error: text do.";
    return [...t].reverse().join("");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// roman_numerals — NOVA Powers Library (pre-installed). Number ko Roman numerals me, ya Roman ko number me badalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "roman_numerals",
  description: "Converts a number into Roman numerals, or Roman into a number.",
  keywords: ["roman numerals","roman number","write in roman"],
  argsHint: "value?: number, roman?: string",
  sampleArgs: {"value":2026},
  expect: "MMXXVI",
  handler: function (args) {
    if (args.roman) {
      const VAL = { I: 1, V: 5, X: 10, L: 50, C: 100, D: 500, M: 1000 };
      const s = String(args.roman).toUpperCase().trim();
      if (!/^[IVXLCDM]+$/.test(s)) return "Error: sahi Roman numeral do (I, V, X, L, C, D, M).";
      let total = 0;
      for (let i = 0; i < s.length; i++) { const cur = VAL[s[i]], next = VAL[s[i + 1]] || 0; total += cur < next ? -cur : cur; }
      return `${s} = ${total}`;
    }
    let n = Math.trunc(Number(args.value));
    if (!n || n < 1 || n > 3999) return "Error: give a value between 1-3999, or a roman numeral.";
    const TABLE = [[1000, "M"], [900, "CM"], [500, "D"], [400, "CD"], [100, "C"], [90, "XC"], [50, "L"], [40, "XL"], [10, "X"], [9, "IX"], [5, "V"], [4, "IV"], [1, "I"]];
    let out = "";
    for (const [v, r] of TABLE) { while (n >= v) { out += r; n -= v; } }
    return `${args.value} in Roman: ${out}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// simple_interest — NOVA Powers Library (pre-installed). Simple interest (saadharan byaj) aur kul rakam nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "simple_interest",
  description: "Finds simple interest and the total amount.",
  keywords: ["simple interest","byaj","interest"],
  argsHint: "principal: number, rate: number (per year %), years: number",
  sampleArgs: {"principal":10000,"rate":10,"years":2},
  expect: "2,000",
  handler: function (args) {
    const p = Number(args.principal), r = Number(args.rate), t = Number(args.years);
    if ([p, r, t].some(isNaN)) return "Error: principal, rate and years must be numbers.";
    const si = (p * r * t) / 100;
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    return `Simple Interest: ₹${f(si)} (principal ₹${f(p)}, ${r}% per year, ${t} years) | Total back: ₹${f(p + si)}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// sip_calculator — NOVA Powers Library (pre-installed). Monthly SIP ka future value estimate nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "sip_calculator",
  description: "Estimates the future value of a monthly SIP.",
  keywords: ["sip","mutual fund","investment","monthly investment"],
  argsHint: "monthly: number, annual_rate: number (%), years: number",
  sampleArgs: {"monthly":5000,"annual_rate":12,"years":10},
  expect: "6,00,000",
  handler: function (args) {
    const m = Number(args.monthly), years = Number(args.years);
    const r = Number(args.annual_rate) / 1200, n = years * 12;
    if ([m, r, n].some(isNaN) || n <= 0) return "Error: give monthly, annual_rate and years correctly.";
    const fv = r === 0 ? m * n : m * ((Math.pow(1 + r, n) - 1) / r) * (1 + r);
    const invested = m * n;
    const f = (x) => Math.round(x).toLocaleString("en-IN");
    return `SIP ₹${f(m)}/month × ${years} years: invested ₹${f(invested)}, estimated value ₹${f(fv)} (gain ₹${f(fv - invested)}, at ${args.annual_rate}% yearly return). This is an estimate, not a guarantee.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// sleep_calculator — NOVA Powers Library (pre-installed). Uthne ke time se 90-minute sleep cycles par sone ke sahi time batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "sleep_calculator",
  description: "From the wake-up time, tells the right bedtimes on 90-minute sleep cycles.",
  keywords: ["sleep time","kab so jau","sleep cycle","neend"],
  argsHint: "wake_time: 'HH:MM'",
  sampleArgs: {"wake_time":"06:30"},
  expect: "Bedtime",
  handler: function (args) {
    const m = String(args.wake_time || "").match(/^(\d{1,2}):(\d{2})$/);
    if (!m) return "Error: give wake_time in 'HH:MM', like 06:30.";
    const wake = new Date(); wake.setHours(Number(m[1]), Number(m[2]), 0, 0);
    const opts = [6, 5, 4].map((cycles) => {
      const bed = new Date(wake.getTime() - cycles * 90 * 60000 - 15 * 60000);
      return `${cycles} cycles (${(cycles * 1.5).toFixed(1)} ghante neend): ${bed.toLocaleTimeString("en-IN", { hour: "numeric", minute: "2-digit", hour12: true })}`;
    });
    return `If you have to wake up at ${args.wake_time}, bedtime options (falling asleep takes ~15 min):\n` + opts.join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// sort_lines — NOVA Powers Library (pre-installed). Text ki lines ko alphabetical order me lagata hai (chahe to duplicates hata kar).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "sort_lines",
  description: "Puts the lines of a text in alphabetical order (removing duplicates if asked).",
  keywords: ["sort lines","alphabetical","lines sort","put in order"],
  argsHint: "text: string, unique?: boolean",
  sampleArgs: {"text":"banana\napple\ncherry"},
  expect: "apple",
  handler: function (args) {
    let lines = String(args.text || "").split("\n").map((s) => s.trim()).filter(Boolean);
    if (!lines.length) return "Error: give a text with lines (each line separate).";
    lines.sort((a, b) => a.localeCompare(b));
    if (args.unique) lines = [...new Set(lines)];
    return lines.join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// subtitle_split — NOVA Powers Library (pre-installed). Lambi script ko subtitle-size tukdon me baant-ta hai (har tukda max N characters).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "subtitle_split",
  description: "Splits a long script into subtitle-size pieces (each piece max N characters).",
  keywords: ["subtitle split","captions split","make subtitles","text tod do"],
  argsHint: "text: string, max_chars?: number",
  sampleArgs: {"text":"This is a long script that has to be split into small subtitle pieces so that it shows clearly on the screen.","max_chars":40},
  expect: "1.",
  handler: function (args) {
    const t = String(args.text || "").trim();
    const max = Math.min(100, Math.max(10, Math.trunc(Number(args.max_chars) || 40)));
    if (!t) return "Error: text do.";
    const words = t.split(/\s+/);
    const chunks = [];
    let cur = "";
    for (const w of words) {
      if ((cur + " " + w).trim().length > max && cur) { chunks.push(cur.trim()); cur = w; }
      else cur += " " + w;
    }
    if (cur.trim()) chunks.push(cur.trim());
    return `Subtitle chunks (${chunks.length}):\n` + chunks.map((c, i) => `${i + 1}. ${c}`).join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// sunrise_sunset — NOVA Powers Library (pre-installed). Di gayi jagah (lat/lng) ka sunrise aur sunset time deta hai; default Delhi.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "sunrise_sunset",
  description: "Gives the sunrise and sunset time for a given place (lat/lng); default Delhi.",
  keywords: ["sunrise","sunset","suraj kab niklega","suraj kab dubega"],
  argsHint: "lat?: number, lng?: number",
  sampleArgs: {"lat":26.502,"lng":83.779},
  expect: "Sunrise",
  handler: async function (args) {
    const lat = Number(args.lat != null ? args.lat : 26.502), lng = Number(args.lng != null ? args.lng : 83.779);
    try {
      const d = await fetchJson(`https://api.sunrise-sunset.org/json?lat=${lat}&lng=${lng}&formatted=0`, 10000);
      if (!d || !d.results) return "Error: the sunrise data did not arrive.";
      const f = (iso) => new Date(iso).toLocaleTimeString("en-IN", { hour: "numeric", minute: "2-digit", hour12: true });
      return `Sunrise: ${f(d.results.sunrise)} | Sunset: ${f(d.results.sunset)} | Day length: ${d.results.day_length} seconds (about ${(Number(d.results.day_length) / 3600).toFixed(1)} hours) — place: lat ${lat}, lng ${lng} (the time is in that place's local clock when the device is in the same zone).`;
    } catch (e) { return `Error: sunrise/sunset did not arrive (${e.message}).`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// thumbnail_text_check — NOVA Powers Library (pre-installed). Thumbnail ke text ko check karta hai — kitne words, padhne me aasan hai ya nahi.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "thumbnail_text_check",
  description: "Checks a thumbnail's text — how many words, whether it is easy to read or not.",
  keywords: ["thumbnail text","thumbnail check","thumbnail title"],
  argsHint: "text: string",
  sampleArgs: {"text":"CAPCUT ULTRA TRICK"},
  expect: "Thumbnail",
  handler: function (args) {
    const t = String(args.text || "").trim();
    if (!t) return "Error: give the thumbnail text.";
    const words = t.split(/\s+/).filter(Boolean);
    const longest = Math.max(...words.map((w) => w.length));
    let verdict = "Very good — short and clear text; it will read easily on a phone.";
    if (words.length > 5) verdict = "A little long — 3-5 words read best on a thumbnail.";
    if (longest > 12) verdict = "One word is very long — shortening it will improve readability.";
    return `Thumbnail text check — Words: ${words.length}, Characters: ${t.length}, sabse lamba shabd: ${longest} characters. Salah: ${verdict}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// timestamp_converter — NOVA Powers Library (pre-installed). Unix timestamp ko human date me, ya date ko timestamp me badalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "timestamp_converter",
  description: "Converts a Unix timestamp into a human date, or a date into a timestamp.",
  keywords: ["unix timestamp","epoch","timestamp to date","date to timestamp"],
  argsHint: "timestamp?: number (seconds), date?: 'YYYY-MM-DD'",
  sampleArgs: {"timestamp":1762347600},
  expect: "2025",
  handler: function (args) {
    if (args.timestamp != null && !isNaN(Number(args.timestamp))) {
      const d = new Date(Number(args.timestamp) * 1000);
      return `Timestamp ${args.timestamp} = ${d.toLocaleString("en-IN")} (UTC: ${d.toUTCString()})`;
    }
    const d = parseDateSafe(args.date);
    if (d) return `Unix timestamp of ${args.date}: ${Math.floor(d.getTime() / 1000)} seconds`;
    return "Error: timestamp (seconds) ya date do.";
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// tip_and_split — NOVA Powers Library (pre-installed). Bill par tip jod kar logon me barabar baant-ta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "tip_and_split",
  description: "Adds a tip to a bill and splits it equally among people.",
  keywords: ["tip","split bill","bill baantna","restaurant bill"],
  argsHint: "bill: number, tip_percent: number, people: number",
  sampleArgs: {"bill":1000,"tip_percent":10,"people":4},
  expect: "275",
  handler: function (args) {
    const bill = Number(args.bill), tip = Number(args.tip_percent ?? 10), people = Math.max(1, Math.trunc(Number(args.people) || 1));
    if (isNaN(bill)) return "Error: the bill amount is needed.";
    const total = bill + (bill * tip) / 100;
    const f = (n) => n.toLocaleString("en-IN", { maximumFractionDigits: 2 });
    return `Bill ₹${f(bill)} + ${tip}% tip = total ₹${f(total)} | Split among ${people} people, each one's share: ₹${f(total / people)}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// travel_time — NOVA Powers Library (pre-installed). Distance aur speed se safar ka samay nikaalta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "travel_time",
  description: "Finds the travel time from distance and speed.",
  keywords: ["travel time","kitna time lagega","travel time","time to reach"],
  argsHint: "distance_km: number, speed_kmph: number",
  sampleArgs: {"distance_km":120,"speed_kmph":60},
  expect: "2 ghante",
  handler: function (args) {
    const d = Number(args.distance_km), s = Number(args.speed_kmph);
    if (!d || !s) return "Error: give distance_km and speed_kmph.";
    const hrs = d / s;
    const h = Math.floor(hrs), min = Math.round((hrs - h) * 60);
    return `${d} km @ ${s} km/h = ${h} ghante ${min} minute (kul ${hrs.toFixed(2)} ghante, bina ruke).`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// url_codec — NOVA Powers Library (pre-installed). Text ko URL-encode ya decode karta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "url_codec",
  description: "URL-encodes or decodes text.",
  keywords: ["url encode","url decode","percent encoding"],
  argsHint: "text: string, mode: 'encode'|'decode'",
  sampleArgs: {"text":"hello world?","mode":"encode"},
  expect: "hello%20world%3F",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t) return "Error: text do.";
    try {
      return String(args.mode || "encode").toLowerCase() === "decode" ? decodeURIComponent(t) : encodeURIComponent(t);
    } catch (e) { return `Error: URL codec fail: ${e.message}`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// video_length_estimate — NOVA Powers Library (pre-installed). Script ke words se video ki anumaanit lambai (minutes) batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "video_length_estimate",
  description: "From a script's words, tells the estimated length of the video (minutes).",
  keywords: ["video length","script duration","how many minutes video","video kitni lambi"],
  argsHint: "text?: string, words?: number",
  sampleArgs: {"words":260},
  expect: "2.0 minute",
  handler: function (args) {
    const words = args.words != null ? Number(args.words) : String(args.text || "").trim().split(/\s+/).filter(Boolean).length;
    if (!words) return "Error: give the script text or the word count.";
    const min = words / 130;
    return `A script of ${words} words will make a video of about ${min.toFixed(1)} minutes (speaking speed ~130 words/minute). For 1 minute, keep ~130 words.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// water_intake — NOVA Powers Library (pre-installed). Wajan ke hisaab se roz kitna paani peena chahiye batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "water_intake",
  description: "Tells how much water should be drunk daily according to weight.",
  keywords: ["water intake","paani kitna peena","hydration"],
  argsHint: "weight_kg: number",
  sampleArgs: {"weight_kg":70},
  expect: "litre",
  handler: function (args) {
    const w = Number(args.weight_kg);
    if (!w) return "Error: weight_kg do.";
    const litres = (w * 35) / 1000;
    return `Daily water: about ${litres.toFixed(2)} litres (about ${Math.round(litres / 0.25)} glasses), at ${w} kg weight (35 ml per kg). A little more in heat/exercise.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// weekday_of — NOVA Powers Library (pre-installed). Kisi tarikh ka weekday (Somvaar/Mangalvaar...) batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "weekday_of",
  description: "Tells the weekday of a date (Monday/Tuesday...).",
  keywords: ["weekday","which day","day of week","somvaar mangalvaar"],
  argsHint: "date: 'YYYY-MM-DD'",
  sampleArgs: {"date":"2026-11-07"},
  expect: "Saturday",
  handler: function (args) {
    const d = parseDateSafe(args.date);
    if (!d) return "Error: give the date in 'YYYY-MM-DD' format.";
    const en = d.toLocaleDateString("en-IN", { weekday: "long" });
    const hi = { Monday: "Monday", Tuesday: "Tuesday", Wednesday: "Wednesday", Thursday: "Thursday", Nova: "Nova", Saturday: "Saturday", Sunday: "Sunday" }[en];
    return `${args.date} is ${en}.`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// wikipedia_summary — NOVA Powers Library (pre-installed). Wikipedia se kisi topic ka chhota summary laata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "wikipedia_summary",
  description: "Brings a short summary of a topic from Wikipedia.",
  keywords: ["wikipedia","wiki","tell me about","information about"],
  argsHint: "topic: string",
  sampleArgs: {"topic":"Taj Mahal"},
  expect: "Taj Mahal",
  handler: async function (args) {
    const topic = String(args.topic || "").trim();
    if (!topic) return "Error: topic do, jaise 'Taj Mahal'.";
    try {
      const data = await fetchJson(`https://en.wikipedia.org/api/rest_v1/page/summary/${encodeURIComponent(topic.replace(/\s+/g, "_"))}`);
      if (!data.extract) return `No Wikipedia summary was found for '${topic}'. Try changing the name a little.`;
      return `${data.title}: ${String(data.extract).slice(0, 900)}`;
    } catch (e) { return `Error: the information did not come from Wikipedia (${e.message}). Check the internet.`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// word_count — NOVA Powers Library (pre-installed). Text ke words, characters, sentences aur lines gin-ta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "word_count",
  description: "Counts a text's words, characters, sentences and lines.",
  keywords: ["word count","count words","shabd ginna","character count"],
  argsHint: "text: string",
  sampleArgs: {"text":"NOVA is a helpful assistant"},
  expect: "Words: 5",
  handler: function (args) {
    const t = String(args.text || "");
    if (!t.trim()) return "Error: give the text to count.";
    const words = t.trim().split(/\s+/).filter(Boolean).length;
    const sentences = (t.match(/[.!?]+/g) || []).length;
    return `Words: ${words} | Characters: ${t.length} (without spaces ${t.replace(/\s/g, "").length}) | Sentences: ${sentences} | Lines: ${t.split("\n").length}`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// word_frequency — NOVA Powers Library (pre-installed). Text me sabse zyada baar aaye shabdon ki list deta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "word_frequency",
  description: "Gives a list of the most frequent words in a text.",
  keywords: ["word frequency","top words","sabse zyada shabd","common words"],
  argsHint: "text: string, top?: number",
  sampleArgs: {"text":"ram shyam ram ram shyam"},
  expect: "ram — 3",
  handler: function (args) {
    const t = String(args.text || "").toLowerCase();
    const words = t.match(/[a-z0-9\u0900-\u097F]+/gi) || [];
    if (!words.length) return "Error: text do.";
    const freq = {};
    for (const w of words) freq[w] = (freq[w] || 0) + 1;
    const top = Object.entries(freq).sort((a, b) => b[1] - a[1]).slice(0, Math.min(20, Math.trunc(Number(args.top) || 10)));
    return "Sabse zyada aaye shabd:\n" + top.map(([w, c], i) => `${i + 1}. ${w} — ${c} baar`).join("\n");
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// working_days_between — NOVA Powers Library (pre-installed). Do tarikhon ke beech working days (Sat-Sun chhod kar) gin-ta hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "working_days_between",
  description: "Counts the working days between two dates (excluding Sat-Sun).",
  keywords: ["working days","business days","working days","office days"],
  argsHint: "from: 'YYYY-MM-DD', to: 'YYYY-MM-DD'",
  sampleArgs: {"from":"2026-11-02","to":"2026-11-06"},
  expect: "5 working",
  handler: function (args) {
    const a = parseDateSafe(args.from), b = parseDateSafe(args.to);
    if (!a || !b) return "Error: give from/to in 'YYYY-MM-DD'.";
    let count = 0; const d = new Date(Math.min(a, b)); const end = new Date(Math.max(a, b));
    while (d <= end) { const day = d.getDay(); if (day !== 0 && day !== 6) count++; d.setDate(d.getDate() + 1); }
    return `Between ${args.from} and ${args.to} there are ${count} working days (excluding Saturday-Sunday).`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// world_clock — NOVA Powers Library (pre-installed). Duniya ke shehron ka abhi ka time batata hai (London, Dubai, New York...).
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "world_clock",
  description: "Tells the current time in the world's cities (London, Dubai, New York...).",
  keywords: ["world clock","time in london","dubai time","america time","time zone"],
  argsHint: "city: string (London, Dubai, New York, Tokyo, Singapore, Sydney, Paris, Los Angeles) ya IANA zone",
  sampleArgs: {"city":"London"},
  expect: "London",
  handler: function (args) {
    const ZONES = { london: "Europe/London", dubai: "Asia/Dubai", "new york": "America/New_York", tokyo: "Asia/Tokyo", singapore: "Asia/Singapore", sydney: "Australia/Sydney", paris: "Europe/Paris", "los angeles": "America/Los_Angeles", india: "Asia/Kolkata", delhi: "Asia/Kolkata", pakistan: "Asia/Karachi", bangladesh: "Asia/Dhaka", nepal: "Asia/Kathmandu", china: "Asia/Shanghai", beijing: "Asia/Shanghai", toronto: "America/Toronto", chicago: "America/Chicago" };
    const q = String(args.city || "").trim();
    const zone = ZONES[q.toLowerCase()] || (q.includes("/") ? q : null);
    if (!zone) return `Error: no time zone found for '${q}'. Ask for one of these: ${Object.keys(ZONES).join(", ")} — or give an IANA zone directly, like 'Europe/London'.`;
    try {
      const t = new Date().toLocaleString("en-IN", { timeZone: zone, weekday: "long", day: "numeric", month: "short", hour: "numeric", minute: "2-digit", second: "2-digit", hour12: true });
      return `Right now in ${q}: ${t} (${zone})`;
    } catch { return `Error: zone '${zone}' is wrong.`; }
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();

(function(){ var module={exports:{}}; var exports=module.exports;
// zodiac_sign — NOVA Powers Library (pre-installed). Janm tarikh se zodiac sign (rashi) batata hai.
// Gateway: search_powers / use_power. Format: evolution wala (name/description/handler).
"use strict";
async function fetchJson(url, timeoutMs) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs || 12000);
  try {
    const res = await fetch(url, { headers: { "User-Agent": "NOVA-Powers/1.0" }, signal: ctrl.signal });
    if (!res.ok) throw new Error("HTTP " + res.status);
    return await res.json();
  } finally { clearTimeout(t); }
}
function parseDateSafe(s) {
  const d = new Date(String(s || ""));
  return isNaN(d.getTime()) ? null : d;
}
module.exports = {
  name: "zodiac_sign",
  description: "Tells the zodiac sign from the date of birth.",
  keywords: ["zodiac","rashi","star sign","sunsign"],
  argsHint: "dob: 'YYYY-MM-DD'",
  sampleArgs: {"dob":"2000-08-15"},
  expect: "Leo",
  handler: function (args) {
    const d = parseDateSafe(args.dob);
    if (!d) return "Error: give dob in 'YYYY-MM-DD' format.";
    const m = d.getMonth() + 1, day = d.getDate();
    const signs = [["Capricorn", 19], ["Aquarius", 18], ["Pisces", 20], ["Aries", 19], ["Taurus", 20], ["Gemini", 20], ["Cancer", 22], ["Leo", 22], ["Virgo", 22], ["Libra", 22], ["Scorpio", 21], ["Sagittarius", 21], ["Capricorn", 31]];
    const sign = day < signs[m - 1][1] ? signs[m - 1][0] : signs[m][0];
    return `Zodiac sign: ${sign} (DOB ${args.dob})`;
  },
  selfTest: async function (ctx) {
    try {
      const r = await module.exports.handler(module.exports.sampleArgs || {}, ctx || {});
      const s = typeof r === "string" ? r : JSON.stringify(r);
      if (!s || s.startsWith("Error")) return false;
      const exp = module.exports.expect;
      if (exp && !s.includes(exp)) return false;
      return true;
    } catch { return false; }
  },
};
if (module.exports && module.exports.name) window.ARAX_POWERS.push(module.exports); })();
