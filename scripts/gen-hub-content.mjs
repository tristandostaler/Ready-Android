// Writes the Kotlin copies of the Hub's starter content: ReadyHubTemplates.kt (scenarios, kits, documents, tasks) and
// ReadyBuiltInReference.kt (reference cards) and LibrarySuggestions.kt (suggested downloads). Run it after the Hub's templates or cards change:
//   node --experimental-strip-types scripts/gen-hub-content.mjs ../shtf-planner
import { readFileSync, writeFileSync, mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const hub = resolve(process.argv[2] || '../shtf-planner');
const out = process.argv[3] || join(dirname(fileURLToPath(import.meta.url)), '../app/src/main/java/com/example/data/local');
process.env.DATA_DIR = mkdtempSync(join(tmpdir(), 'ready-gen-')); // importing the Hub's modules must never touch a real database
const load = (p) => import(pathToFileURL(join(hub, p)).href);
const T = await load('server/templates.mjs');
const { REFERENCE } = await load('client/src/lib/reference.ts');

const q = (s) => JSON.stringify(String(s ?? '')).replace(/\$/g, '\\$');
const dbl = (n) => (Number.isInteger(n) ? `${n}.0` : String(n));
const severity = (impact) => (impact >= 4 ? 'high' : impact === 3 ? 'medium' : 'low');
const join2 = (rows, pad) => rows.map((r) => pad + r).join(',\n');

const scenarios = Object.entries(T.SCENARIO_TEMPLATES).map(([id, s]) => `        ScenarioTemplate(
            id = ${q(id)},
            title = ${q(s.name)},
            icon = ${q(s.icon)},
            severity = ${q(severity(s.impact))},
            summary = ${q(s.description)},
            category = ${q(s.category)},
            likelihood = ${s.likelihood},
            impact = ${s.impact},
            durationDays = ${s.duration_days},${s.water_days ? `\n            waterDays = ${s.water_days},` : ''}
            strategy = ${q(s.strategy)},
            triggers = ${q(s.triggers)},
            steps = listOf(
${join2(['prepare', 'trigger', 'during', 'after'].flatMap((ph) => (s.steps[ph] || []).map((p) => `ScenarioStepTemplate(${q(ph)}, ${q(p.text)}, priority = ${q(p.priority)})`)), '                ')}
            )
        )`);

const kits = Object.entries(T.LIST_TEMPLATES).map(([id, l]) => `        KitTemplate(
            id = ${q(id)},
            name = ${q(l.name)},
            kind = ${q(l.kind)},
            description = ${q(l.description)},
            icon = ${q(l.icon)},
            items = listOf(
${join2(l.items.map((i) => `KitItemTemplate(${q(i.name)}, ${dbl(i.qty)}, ${q(i.unit)}, ${q(i.category)}, priority = ${q(i.priority || 'normal')}, notes = ${q(i.notes)})`), '                ')}
            )
        )`);

const documents = T.DOCUMENT_TEMPLATES.map((d) => (Array.isArray(d) ? d : [d.name, d.category, d.priority, d.why])).map((d) => `        listOf(${d.slice(0, 4).map(q).join(', ')})`);
const tasks = T.TASK_TEMPLATES.map(([title, category, days, priority]) => `        TaskTemplate(${q(title)}, ${q(category)}, ${days ?? 'null'}, ${q(priority || 'normal')})`);

writeFileSync(join(out, 'ReadyHubTemplates.kt'), `package com.example.data.local

// GENERATED from shtf-planner/server/templates.mjs — same starter content as the web app.
// Regenerate rather than editing by hand: scripts/gen-hub-content.mjs

object ReadyHubTemplates {
    val SCENARIOS: List<ScenarioTemplate> = listOf(
${scenarios.join(',\n')}
    )

    val KITS: List<KitTemplate> = listOf(
${kits.join(',\n')}
    )

    /** name, category, priority, why */
    val DOCUMENTS: List<List<String>> = listOf(
${documents.join(',\n')}
    )

    /** Recurring maintenance and drills. */
    val TASKS: List<TaskTemplate> = listOf(
${tasks.join(',\n')}
    )
}
`);

const raw = (s) => { if (s.includes('"""') || /\$[A-Za-z{]/.test(s)) throw new Error(`Cannot write as a raw string: ${s.slice(0, 60)}`); return `"""${s}"""`; };
writeFileSync(join(out, 'ReadyBuiltInReference.kt'), `package com.example.data.local

// GENERATED from shtf-planner/client/src/lib/reference.ts — keep the two in step.
// Regenerate rather than editing by hand: scripts/gen-hub-content.mjs
// Offline reference cards based on CDC, EPA, USDA, FEMA, Red Cross / AHA and Stop the Bleed public guidance.
// They are reminders, not training.

data class BuiltInReferenceCard(val key: String, val icon: String, val title: String, val body: String)

object ReadyBuiltInReference {
    val CARDS: List<BuiltInReferenceCard> = listOf(
${REFERENCE.map((c) => `        BuiltInReferenceCard(
            key = ${q(c.key)},
            icon = ${q(c.icon)},
            title = ${q(c.title)},
            body = ${raw((c.body ?? c.md).trim())}
        )`).join(',\n')}
    )
}
`);

const { SUGGESTIONS, LIBRARY_CATEGORIES } = await import(pathToFileURL(join(hub, 'shared/library-catalog.mjs')).href);
const field = (k, v) => (v == null ? '' : `, ${k} = ${typeof v === 'number' ? v : q(v)}`);
writeFileSync(join(out, 'LibrarySuggestions.kt'), `package com.example.data.local

// GENERATED from shtf-planner/shared/library-catalog.mjs — what the Library page suggests to download.
// Regenerate rather than editing by hand: scripts/gen-hub-content.mjs

object LibrarySuggestions {
    val CATEGORIES: List<String> = listOf(${LIBRARY_CATEGORIES.map(q).join(', ')})

    val ALL: List<LibrarySuggestion> = listOf(
${SUGGESTIONS.map((s) => `        LibrarySuggestion(${[s.key, s.title, s.about, s.category, s.icon].map(q).join(', ')}${field('kiwix', s.kiwix)}${field('flavour', s.flavour)}${field('url', s.url)}${field('mb', s.mb)}${field('lang', s.lang)})`).join(',\n')}
    )
}
`);
console.log(`${SUGGESTIONS.length} library suggestions`);
console.log(`${scenarios.length} scenarios, ${kits.length} kits, ${documents.length} documents, ${tasks.length} tasks, ${REFERENCE.length} cards`);
