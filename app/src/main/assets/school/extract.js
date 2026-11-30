// SPDX-License-Identifier: AGPL-3.0-only

// Source formats documented in docs/RESEARCH.md.
(() => {
    const text = node => (node?.textContent || "").trim();
    const cells = row => Array.from(row?.cells || []);
    const fields = (record) => ({
        name: record.KCMC,
        code: record.KCDM,
        section: record.JXBH || record.JXBID || record.JXBMC,
        teacher: record.RKJS,
        schedule: record.PKSJDD,
        notes: record.XKBZ,
        examTime: record.KSSJ,
        examPlace: record.KSDD
    });

    function undergraduateOffice() {
        function extract(doc) {
            const heading = text(doc.querySelector("#dqxnxqkclb"));
            const tables = Array.from(doc.querySelectorAll("table"));
            for (const table of tables) {
                const bodyRows = Array.from(table.tBodies).flatMap(body => Array.from(body.rows));
                const candidates = Array.from(table.rows || bodyRows);
                const head = [table.tHead?.rows[0], ...candidates.slice(0, 5)].find(row => {
                    const labels = cells(row).map(text);
                    return labels.some(label => /课程名|课程号|课程代码/.test(label)) &&
                        labels.some(label => /时间|地点|上课/.test(label));
                });
                // The original NJU page has a fixed column order and sometimes omits recognizable headings.
                // Only use that layout when the official term marker and real scheduling text are both present.
                const knownRows = heading && bodyRows.some(row => {
                    const values = cells(row);
                    return values.length >= 10 && text(values[2]) &&
                        /(?:周|星期)[一二三四五六日天]|自由时间/.test(text(values[6]));
                });
                if (!head && !knownRows) continue;
                const headers = cells(head).map(node => text(node).replace(/\s+/g, ""));
                const column = (pattern, fallback) => {
                    const index = headers.findIndex(label => pattern.test(label));
                    return index < 0 ? fallback : index;
                };
                const nameIndex = column(/课程名/, 2);
                const scheduleIndex = column(/时间地点|上课时间|上课地点|排课信息/, 6);
                const courses = bodyRows.flatMap(row => {
                    const values = cells(row);
                    if (row === head || values.length <= Math.max(nameIndex, scheduleIndex) ||
                        values.filter(cell => cell.tagName === "TD").length < 4) return [];
                    const name = text(values[nameIndex]);
                    if (!name || /^(课程名称|课程名|暂无数据|暂无课程)$/.test(name)) return [];
                    const schedule = values[scheduleIndex];
                    return [{
                        name,
                        code: text(values[column(/课程号|课程代码/, 1)]),
                        section: text(values[column(/教学班号|教学班代码/, -1)]),
                        teacher: text(values[column(/教师/, 4)]),
                        schedule: schedule?.innerText || text(schedule),
                        examTime: text(values[column(/考试时间/, 10)]),
                        examPlace: text(values[column(/考试地点/, -1)]),
                        notes: text(values[column(/备注|详情/, 8)])
                    }];
                });
                if (courses.length) return {term: heading, courses};
            }
            return null;
        }
        const result = extract(document);
        if (result) return result;
        for (const frame of document.querySelectorAll("iframe")) {
            try {
                const embedded = frame.contentDocument;
                if (embedded && embedded.location.origin === location.origin) {
                    const schedule = extract(embedded);
                    if (schedule) return schedule;
                }
            } catch (_) { /* an unrelated frame is not a schedule source */ }
        }
        return null;
    }

    function undergraduateSelection() {
        const panel = Array.from(document.querySelectorAll(".course-body")).pop();
        const header = Array.from(document.querySelectorAll(".course-head")).pop();
        if (!panel || !header) return null;
        const labels = Array.from(header.firstElementChild?.children || []).map(text);
        const column = (pattern, fallback) => {
            const index = labels.findIndex(label => pattern.test(label));
            return index < 0 ? fallback : index;
        };
        const courses = Array.from(panel.children).filter(
            row => row.children.length >= 4 && !row.classList.contains("wdbm-course-tr")
        ).map(row => {
            const values = row.children;
            const schedule = values[column(/时间地点/, 3)];
            const notes = values[column(/备注/, 6)];
            return {
                name: text(values[column(/课程名/, 1)]),
                teacher: text(values[column(/教师/, 2)]),
                code: text(values[column(/课程号|课程代码/, -1)]),
                section: text(values[column(/教学班号|教学班代码/, -1)]),
                schedule: schedule?.children.length ? Array.from(schedule.children).map(text).join(";") : text(schedule),
                notes: notes?.title || text(notes)
            };
        });
        return {term: text(document.querySelector(".currentTerm")), courses};
    }

    async function graduateOffice() {
        const base = "/gsapp/sys/wdkbapp/modules/xskcb/";
        async function read(method, form) {
            const response = await fetch(base + method + ".do", {
                method: "POST",
                credentials: "same-origin",
                body: form
            });
            if (!response.ok) throw new Error("school response");
            const rows = (await response.json()).datas?.[method]?.rows;
            if (!Array.isArray(rows)) throw new Error("missing rows");
            return rows;
        }
        const terms = await read("kfdxnxqcx");
        const sorted = terms.filter(term => term.XNXQDM).sort((a,b) => a.PX - b.PX);
        const term = sorted[0];
        if (!term) throw new Error("missing term");
        const rows = await read("xsjxrwcx", new URLSearchParams({XNXQDM: term.XNXQDM}));
        return {term: term.XNXQDM_DISPLAY || term.XNXQDM, courses: rows.map(fields)};
    }

    function graduateSelection() {
        const data = JSON.parse(document.body.innerText);
        if (!Array.isArray(data.results)) throw new Error("missing rows");
        const term = data.results.at(-1)?.XNXQMC;
        return {term, courses: data.results.filter(record => record.XNXQMC === term).map(fields)};
    }

    const readers = {undergraduateOffice, undergraduateSelection, graduateOffice, graduateSelection};
    window.__njuscheduleRead = (type) => {
        window.__njuscheduleResult = null;
        Promise.resolve().then(() => readers[type]()).then(
            payload => { window.__njuscheduleResult = JSON.stringify(payload || {waiting: true}); },
            () => { window.__njuscheduleResult = JSON.stringify({error: true}); }
        );
    };
})();

