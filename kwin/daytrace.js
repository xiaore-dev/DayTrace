// Keep the timer reachable for the lifetime of this script's JS engine.
var daytraceSnapshotTimer = new QTimer();

(function () {
    "use strict";

    const watchedWindows = new WeakSet();
    const service = "org.daytrace.Collector";

    function send(method, kind, app, title) {
        callDBus(service, "/org/daytrace/Collector", service, method,
            new Date().toISOString(), kind, app, title);
    }

    function observe(eventType, window) {
        if (!window) {
            const state = { initial_window: "initial_none", window_activated: "cleared", snapshot: "none" };
            send("WindowSnapshot", state[eventType], "", "");
            return;
        }
        if (!watchedWindows.has(window)) {
            window.captionChanged.connect(function () {
                if (window === workspace.activeWindow) {
                    observe("title_changed", window);
                }
            });
            watchedWindows.add(window);
        }
        const app = String(window.resourceClass || "");
        const title = String(window.caption || "");
        if (!app.trim() || app.includes("\0") || title.includes("\0") ||
                Array.from(app).length > 256 || Array.from(title).length > 4096) {
            send("WindowSnapshot", eventType === "initial_window" ? "initial_unknown" : "unknown", "", "");
        } else if (eventType === "snapshot") {
            send("WindowSnapshot", "present", app, title);
        } else {
            send("RecordEvent", eventType, app, title);
        }
    }

    workspace.windowActivated.connect(function (window) {
        observe("window_activated", window);
    });
    observe("initial_window", workspace.activeWindow);
    daytraceSnapshotTimer.interval = 60000;
    daytraceSnapshotTimer.timeout.connect(function () {
        observe("snapshot", workspace.activeWindow);
    });
    daytraceSnapshotTimer.start();
})();
