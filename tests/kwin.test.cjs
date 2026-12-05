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
    runInNewContext(script, { workspace, callDBus: (...args) => calls.push(args) });
    function activate(window) {
        workspace.activeWindow = window;
        workspace.windowActivated.emit(window);
    }
    return { calls, workspace, activate };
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

    assert.deepEqual(calls.map(call => call.slice(5)), [['window_activated', 'editor', '']]);
});

test('drops embedded NULs before marshalling a D-Bus string', () => {
    const window = { resourceClass: 'editor', caption: 'a\0b', captionChanged: signal() };
    const { calls } = load(window);

    window.resourceClass = 'app\0id';
    window.caption = 'synthetic';
    window.captionChanged.emit();
    assert.equal(calls.length, 0);

    window.resourceClass = 'editor';
    window.captionChanged.emit();
    assert.deepEqual(calls[0].slice(5), ['title_changed', 'editor', 'synthetic']);
});
