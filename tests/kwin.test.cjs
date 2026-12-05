const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { test } = require('node:test');
const { runInNewContext } = require('node:vm');

const script = readFileSync(require.resolve('../kwin/daytrace.js'), 'utf8');

function signal() {
    const listeners = [];
    return {
        connect(listener) { listeners.push(listener); },
        emit(...args) { listeners.forEach(listener => listener(...args)); },
        listeners,
    };
}

function load(initialWindow) {
    const calls = [];
    const workspace = { activeWindow: initialWindow, windowActivated: signal() };
    class QTimer {
        timeout = signal();
        start() { this.started = true; }
    }
    const context = { workspace, QTimer, callDBus: (...args) => calls.push(args) };
    runInNewContext(script, context);
    function activate(window) {
        workspace.activeWindow = window;
        workspace.windowActivated.emit(window);
    }
    return { calls, workspace, activate, timer: context.daytraceSnapshotTimer };
}

test('sends initial, switch and active-title events with one listener per window', () => {
    const first = { resourceClass: 'editor', caption: '起始标题', captionChanged: signal() };
    const second = { resourceClass: 'browser', caption: '第二个窗口', captionChanged: signal() };
    const { calls, workspace, activate } = load(first);

    activate(second);
    first.caption = '后台改名';
    first.captionChanged.emit();
    activate(first);
    first.caption = '前台改名';
    first.captionChanged.emit();

    assert.equal(workspace.windowActivated.listeners.length, 1);
    assert.equal(first.captionChanged.listeners.length, 1);
    assert.equal(second.captionChanged.listeners.length, 1);
    assert.deepEqual(calls.map(call => call.slice(5)), [
        ['initial_window', 'editor', '起始标题'],
        ['window_activated', 'browser', '第二个窗口'],
        ['window_activated', 'editor', '后台改名'],
        ['title_changed', 'editor', '前台改名'],
    ]);
    for (const call of calls) {
        assert.deepEqual(call.slice(0, 4), [
            'org.daytrace.Collector', '/org/daytrace/Collector', 'org.daytrace.Collector', 'RecordEvent',
        ]);
        assert.equal(new Date(call[4]).toISOString(), call[4]);
    }
});

test('handles no active window and windows without an application identifier', () => {
    const { calls, activate } = load(null);
    const unknown = { resourceClass: '', caption: 'implicit', captionChanged: signal() };
    const known = { resourceClass: 'editor', caption: '', captionChanged: signal() };

    activate(unknown);
    activate(known);
    activate(null);
    known.captionChanged.emit();

    assert.deepEqual(calls.map(call => [call[3], ...call.slice(5)]), [
        ['WindowSnapshot', 'initial_none', '', ''], ['WindowSnapshot', 'unknown', '', ''],
        ['RecordEvent', 'window_activated', 'editor', ''], ['WindowSnapshot', 'cleared', '', ''],
    ]);
});

test('drops embedded NULs before marshalling a D-Bus string', () => {
    const window = { resourceClass: 'editor', caption: 'a\0b', captionChanged: signal() };
    const { calls } = load(window);

    window.resourceClass = 'app\0id';
    window.caption = 'synthetic';
    window.captionChanged.emit();
    assert.deepEqual(calls.map(c => c.slice(5)), [['initial_unknown', '', ''], ['unknown', '', '']]);

    window.resourceClass = 'editor';
    window.captionChanged.emit();
    assert.deepEqual(calls.at(-1).slice(5), ['title_changed', 'editor', 'synthetic']);
});

test('timer resamples the actual foreground after a missed delivery', () => {
    const { calls, workspace, timer } = load(null);
    assert.equal(timer.started, true);
    assert.equal(timer.interval, 60000);
    workspace.activeWindow = { resourceClass: 'editor', caption: '合成', captionChanged: signal() };
    timer.timeout.emit();
    assert.deepEqual(calls.at(-1).slice(5), ['present', 'editor', '合成']);
    workspace.activeWindow.caption = 'x'.repeat(4097);
    timer.timeout.emit();
    assert.deepEqual(calls.at(-1).slice(5), ['unknown', '', '']);
    workspace.activeWindow = null;
    timer.timeout.emit();
    assert.deepEqual(calls.at(-1).slice(5), ['none', '', '']);
});
