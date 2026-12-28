// _foldscan.mjs - the single-use temporaries a body declares (impl_specs/linear-form-plan.md,
// section 5 and step 5).
//
// Walks a `--showLinearRepresentation` dump and counts, over every body, the slots the
// compiler made (kind `Temp` or `Expression`) that have exactly one write and one read -
// the ones a fold could inline at their use - split by whether the slot is typed, the typed
// ones by the op that defines them, and the pure ones by the type they carry. The count is
// the frame's own (`ilAnalyze`), over the bodies the dump shows - functions and closures. A
// body the emitter derives without a dump of its own (a machine's step) is not in it, where
// the compiler's counter under `--diagnostics il` (`typed single-use temporaries`) counts
// every body it emits: that number is the larger one, by design.
//
//   bun tools/_foldscan.mjs              # dump the compiler's own tree (tools/roots.mjs)
//                                        # with ./simse.exe, then scan it
//   bun tools/_foldscan.mjs il.txt       # scan a dump taken by hand:
//                                        #   simse --root ... --showLinearRepresentation 2> il.txt
//
// What the count means: `ilTypedTempFolds` (src/codegen/IlSlot.kt) is the decision the
// emitter makes at spelling, and the compiler's own counter under `--diagnostics il`
// (`typed single-use temporaries`, and the refusals by reason) is the authoritative reading.
// The split below is the tool's first cut: the two op kinds that fold unconditionally, the
// kinds that stay declared (a call's result, an aggregate), and the rest by the type they
// carry - a scalar or a handle folds when nothing comes between its one definition and its
// one read, and a record stays declared, its copy a named object (the bench row `graph`,
// impl_specs/capability-matrix.md).

import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { spawnSync } from "node:child_process";
import * as path from "node:path";
import { compilerRoots } from "./roots.mjs";

const REPO = path.resolve(import.meta.dir, "..");

// The op kinds whose first operand is the slot they write.
const WRITES_FIRST = new Set([
  "SetVar", "SetVar_Null", "BinaryOp", "UnaryOp", "Cast", "Box", "Deref", "CopyValue",
  "GetField", "GetIndex", "FieldAddr", "IndexAddr", "GetStatic", "GetStaticAddr", "Addr",
  "Call", "CallIndirect", "CallCtor", "Pack", "Concat", "Lambda", "Unsupported",
]);
function splitOperands(text) {
  const parts = [];
  let start = 0, inQuote = null;
  for (let i = 0; i < text.length; i++) {
    const ch = text[i];
    if (inQuote) { if (ch === inQuote) inQuote = null; continue; }
    if (ch === '"' || ch === "'") { inQuote = ch; continue; }
    if (ch === "," && text[i + 1] === " ") { parts.push(text.slice(start, i)); start = i + 2; i++; }
  }
  parts.push(text.slice(start));
  return parts.map((p) => p.trim()).filter((p) => p.length > 0);
}

// The class of a type as the dump spells it (`ilIsScalarOrHandle` in the compiler).
const SCALARS = new Set(["Int", "Int8", "Int16", "Int32", "Int64", "Float32", "Float64", "Bool", "Char", "RawPtr"]);
function typeClass(text) {
  if (text.startsWith("*") || text.startsWith("&") || text.startsWith("PList<")) return "handle";
  if (SCALARS.has(text)) return "scalar";
  return "record";
}

let dumpPath = process.argv[2];
if (!dumpPath || dumpPath === "--dump") {
  mkdirSync(path.join(REPO, "build"), { recursive: true });
  dumpPath = path.join(REPO, "build", "_foldscan.il.txt");
  const args = [];
  for (const root of compilerRoots) args.push("--root", root);
  args.push("--showLinearRepresentation", "-o", path.join(REPO, "build", "_foldscan.cpp"));
  const p = spawnSync(path.join(REPO, "simse.exe"), args, { cwd: REPO, encoding: "utf8", maxBuffer: 1 << 30 });
  if (p.status !== 0) { console.log(p.stdout.split("\n").slice(0, 5).join("\n")); process.exit(1); }
  writeFileSync(dumpPath, p.stderr);
}
const dump = readFileSync(dumpPath, "utf8").split(/\r?\n/);
let body = null;
const bodies = [];
for (const line of dump) {
  if (line.startsWith("# ")) {
    body = { ops: [], vars: new Map(), methods: new Map(), types: new Map() };
    bodies.push(body);
    continue;
  }
  if (!body) continue;
  if (line.startsWith("types:")) {
    for (const entry of line.slice(line.indexOf(":") + 1).trim().split(/\s{3,}/)) {
      const em = entry.match(/^(\d+) (.*)$/);
      if (em) body.types.set(Number(em[1]), em[2]);
    }
    continue;
  }
  if (line.startsWith("vars:")) {
    for (const entry of line.slice(line.indexOf(":") + 1).trim().split(/\s{3,}/)) {
      const em = entry.match(/^(\d+) ([^:]+):(\d+):([A-Za-z]+)/);
      if (em) body.vars.set(em[2], { index: Number(em[1]), type: Number(em[3]), kind: em[4] });
    }
    continue;
  }
  if (line.startsWith("methods:")) {
    for (const entry of line.slice(line.indexOf(":") + 1).trim().split(/\s{3,}/)) {
      const em = entry.match(/^(\d+) ([^:]+):([A-Za-z]+):(\d+)(.*)$/);
      if (em) {
        const wm = em[5].match(/:writes=([\d,]+)/);
        const writes = new Set(wm ? wm[1].split(",").map(Number) : []);
        const held = body.methods.get(em[2]);
        if (held) { for (const w of writes) held.add(w); }
        else body.methods.set(em[2], writes);
      }
    }
    continue;
  }
  if (line.startsWith("pool:") || line.startsWith("labels:") || line.startsWith("## closure")) continue;
  const m = line.match(/^\s*(\d+)\s+,\s+([A-Za-z_]+)(.*)$/);
  if (m) {
    body.ops.push({ kind: m[2], operands: splitOperands(m[3].replace(/\s*#.*$/, "")) });
  }
}

let made = 0, single = 0, singleTyped = 0, singleUntyped = 0;
const byDef = new Map();
const byKind = new Map();
const byClass = new Map();
// What the emitter does with a typed single-use temporary (`ilTypedTempFolds`): two op kinds
// always folded, a call's result and an aggregate declared, the rest by the type they carry.
const ALWAYS = new Set(["SetVar_Null", "GetStatic"]);
const STAYS = new Set(["Call", "CallIndirect", "CallCtor", "Concat", "Lambda", "Unsupported", "?"]);
// The frame's counting (`ilAnalyze`, src/codegen/IlSlot.kt), which is what the decision reads:
// a definition is a writing op's first operand, any other slot operand is a read, an argument
// at an `Out` position is neither (the callee's write), and a declaration is storage only.
const STORAGE = new Set(["Declare", "DeclareInit", "Label"]);
for (const body of bodies) {
  const writes = new Map(), reads = new Map(), defKind = new Map();
  for (const op of body.ops) {
    const isCall = op.kind === "Call" || op.kind === "CallVoid";
    const mask = isCall ? body.methods.get(op.operands[op.kind === "Call" ? 1 : 0]) : undefined;
    const argBase = op.kind === "Call" ? 2 : 1;
    const writesFirst = WRITES_FIRST.has(op.kind);
    for (let i = 0; i < op.operands.length; i++) {
      const name = op.operands[i];
      const v = body.vars.get(name);
      if (!v || (v.kind !== "Temp" && v.kind !== "Expression")) continue;
      if (STORAGE.has(op.kind)) continue;
      if (isCall && mask && i >= argBase && mask.has(i - argBase)) continue;
      if (writesFirst && i === 0) {
        writes.set(name, (writes.get(name) ?? 0) + 1);
        defKind.set(name, op.kind);
      } else {
        reads.set(name, (reads.get(name) ?? 0) + 1);
      }
    }
  }
  for (const [name, v] of body.vars) {
    if (v.kind !== "Temp" && v.kind !== "Expression") continue;
    made++;
    const w = writes.get(name) ?? 0, r = reads.get(name) ?? 0;
    byKind.set(v.kind, (byKind.get(v.kind) ?? 0) + 1);
    if (w !== 1 || r !== 1) continue;
    single++;
    const typed = body.types.get(v.type) !== "?";
    if (typed) {
      singleTyped++;
      const k = defKind.get(name) ?? "?";
      byDef.set(k, (byDef.get(k) ?? 0) + 1);
      if (!ALWAYS.has(k) && !STAYS.has(k)) {
        const cls = typeClass(body.types.get(v.type));
        byClass.set(cls, (byClass.get(cls) ?? 0) + 1);
      }
    } else {
      singleUntyped++;
    }
  }
}
console.log(`bodies: ${bodies.length}; compiler-made slots: ${made} (${[...byKind.entries()].map(([k, n]) => `${k} ${n}`).join(", ")})`);
console.log(`single-use (one write, one read): ${single} - typed ${singleTyped}, untyped ${singleUntyped}`);
console.log("the typed ones, by the op that defines them:");
for (const [k, n] of [...byDef.entries()].sort((a, b) => b[1] - a[1])) {
  const note = ALWAYS.has(k) ? "  (always folded)" : STAYS.has(k) ? "  (a call's result or an aggregate: stays declared)" : "  (folds by type and position)";
  console.log(`  ${String(n).padStart(6)}  ${k}${note}`);
}
let always = 0, stays = 0, scope = 0;
for (const [k, n] of byDef) {
  if (ALWAYS.has(k)) always += n;
  else if (STAYS.has(k)) stays += n;
  else scope += n;
}
console.log(`of the typed single-use: ${always} always fold, ${stays} are a call's result or an aggregate, ${scope} are a pure read or a computation`);
console.log(`  of those ${scope}, by type: ${[...byClass.entries()].map(([k, n]) => `${k} ${n}`).join(", ")} - the scalar and handle ones are the folding rule's scope, the record ones stay declared`);
