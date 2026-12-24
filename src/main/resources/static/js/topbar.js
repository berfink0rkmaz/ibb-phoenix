(function () {
    'use strict';

    // Dark / light theme switch, remembered in the browser.
    var toggle = document.getElementById('theme-toggle');
    if (toggle) {
        toggle.addEventListener('click', function () {
            var root = document.documentElement;
            var next = root.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
            root.setAttribute('data-theme', next);
            try { localStorage.setItem('phoenix-theme', next); } catch (e) { /* ignore */ }
        });
    }

    // The mode switch ("JAR Kurtarma" / "Java Yükseltme") is made of plain links to the two pages.

    // Live Artifactory badge: asks the server after the page has loaded, then every 60 seconds.
    var badge = document.getElementById('artifactory-badge');
    var detail = document.getElementById('artifactory-detail');

    function show(state, text) {
        badge.classList.remove('checking', 'online', 'offline');
        badge.classList.add(state);
        detail.textContent = text;
    }

    function refresh() {
        fetch('/web/artifactory/status', { cache: 'no-store' })
            .then(function (response) {
                if (!response.ok) { throw new Error('HTTP ' + response.status); }
                return response.json();
            })
            .then(function (status) {
                if (status.reachable) {
                    show('online', '(' + status.latencyMs + 'ms)');
                } else {
                    show('offline', '(erişilemiyor)');
                }
            })
            .catch(function () { show('offline', '(erişilemiyor)'); });
    }

    if (badge && detail) {
        refresh();
        setInterval(refresh, 60000);
    }
})();
