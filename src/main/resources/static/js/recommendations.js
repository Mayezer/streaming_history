(() => {
    const view = document.querySelector('main[data-auto-learning="true"]');
    if (!view) return;
    const version = view.dataset.modelVersion;
    const status = document.getElementById('automatic-learning-status');
    async function check() {
        try {
            const response = await fetch('/recommendations/learning', {cache: 'no-store', credentials: 'same-origin'});
            if (response.ok) {
                const state = await response.json();
                if (!state.enabled) return;
                if (state.version && state.version !== version) {
                    window.location.reload();
                    return;
                }
                if (status) status.textContent = state.message;
            }
        } catch (_) { /* Uma falha temporária não interrompe a lista já aberta. */ }
        window.setTimeout(check, 3000);
    }
    window.setTimeout(check, 3000);
})();
