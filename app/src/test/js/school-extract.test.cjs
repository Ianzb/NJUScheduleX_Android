const assert = require('node:assert/strict')
const { readFileSync } = require('node:fs')
const { test } = require('node:test')
const vm = require('node:vm')
const { join } = require('node:path')

const script = readFileSync(join(__dirname, '../../main/assets/school/extract.js'), 'utf8')

async function run(type, document, fetch) {
    const window = {}
    vm.runInNewContext(script, { window, document, fetch, URLSearchParams })
    window.__njuscheduleRead(type)
    await new Promise(resolve => setImmediate(resolve))
    return JSON.parse(window.__njuscheduleResult)
}

const node = (textContent, children = []) => ({ textContent, children })
const cell = (value, tagName = 'TD') => ({ ...node(value), tagName })

test('本科教务 DOM 按标题读取并保留课程的多段文本', async () => {
    const headings = ['序号', '课程代码', '课程名称', '教学班号', '教师', '状态', '时间地点', '课程性质', '备注', '学分', '考试时间']
    const header = { cells: headings.map(title => cell(title, 'TH')) }
    const schedule = '周三 2-4节 1-3周 A\n周五 7节 4-6周 B'
    const row = { cells: ['', 'A102', '微积分', '02', '教师甲', '', schedule, '', '备注', '', '期末'].map(value => cell(value)) }
    const table = { tHead: { textContent: headings.join(' '), rows: [header] }, tBodies: [{ rows: [row] }] }
    const result = await run('undergraduateOffice', {
        querySelector: () => node('2026秋'), querySelectorAll: () => [table],
    })
    assert.equal(result.term, '2026秋')
    assert.equal(result.courses[0].schedule, schedule)
    assert.equal(result.courses[0].section, '02')
})

test('本科选课选中已选列表并保留两段课程', async () => {
    const header = { firstElementChild: { children: ['序号', '课程名称', '教师', '时间地点'].map(value => node(value)) } }
    const row = {
        classList: { contains: () => false },
        children: [node('1'), node('线性代数'), node('教师乙'), node('', [node('周一 3节 2-6周 C'), node('自由时间')])],
    }
    const result = await run('undergraduateSelection', {
        querySelector: () => node('2026秋'),
        querySelectorAll: selector => selector === '.course-body' ? [{ children: [row] }] : [header],
    })
    assert.equal(result.courses[0].schedule, '周一 3节 2-6周 C;自由时间')
})

test('研究生教务以当前会话读取指定学期数据', async () => {
    const data = {
        kfdxnxqcx: [{ PX: 1, XNXQDM: '20261', XNXQDM_DISPLAY: '2026秋' }],
        xsjxrwcx: [{ KCMC: '高等代数', KCDM: 'G001', PKSJDD: '5-9单周 星期五[3-4节]教室' }],
    }
    const result = await run('graduateOffice', {}, async (path, options) => {
        assert.equal(options.credentials, 'same-origin')
        const key = path.split('/').pop().replace('.do', '')
        if (key === 'xsjxrwcx') assert.equal(options.body.get('XNXQDM'), '20261')
        return { ok: true, json: async () => ({ datas: { [key]: { rows: data[key] } } }) }
    })
    assert.equal(result.term, '2026秋')
    assert.equal(result.courses[0].code, 'G001')
})

test('研究生选课保留同学期课程和未定安排', async () => {
    const results = [
        { XNXQMC: '2026春', KCMC: '过往课程' },
        { XNXQMC: '2026秋', KCMC: '实践', PKSJDD: null },
    ]
    const result = await run('graduateSelection', {
        body: { innerText: JSON.stringify({ results }) },
    })
    assert.equal(result.term, '2026秋')
    assert.deepEqual(result.courses.map(course => course.name), ['实践'])
    assert.equal(result.courses[0].schedule, null)
})

