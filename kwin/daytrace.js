(function () {
    "use strict";

    const watchedWindows = new WeakSet();

    function record(eventType, window) {
        const app = String(window.resourceClass || "");
        if (!app.trim() || app.includes("\0")) {
            return;
        }
        const title = String(window.caption || "");
        // D-Bus strings cannot carry an embedded NUL.
        if (title.includes("\0")) {
            return;
        }
        callDBus(
            "org.daytrace.Collector",
            "/org/daytrace/Collector",
            "org.daytrace.Collector",
            "RecordEvent",
            new Date().toISOString(),
            eventType,
            app,
            title
        );
    }

    function observe(eventType, window) {
        if (!window) {
            return;
        }
        if (!watchedWindows.has(window)) {
            window.captionChanged.connect(function () {
                if (window === workspace.activeWindow) {
                    record("title_changed", window);
                }
            });
            watchedWindows.add(window);
        }
        record(eventType, window);
    }

    workspace.windowActivated.connect(function (window) {
        observe("window_activated", window);
    });
    observe("initial_window", workspace.activeWindow);
})();
