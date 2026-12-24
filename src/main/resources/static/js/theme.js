// Runs in <head> so the saved theme is applied before the page is drawn (no flash of the wrong theme).
(function () {
    var saved = null;
    try { saved = localStorage.getItem('phoenix-theme'); } catch (e) { /* storage may be blocked */ }
    if (saved === 'light' || saved === 'dark') {
        document.documentElement.setAttribute('data-theme', saved);
    }
})();
