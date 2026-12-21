document.addEventListener('submit', async (event) => {
    const form = event.target;
    if (!form.matches('form[data-availability]')) return;
    event.preventDefault();
    const section = form.closest('section');
    const button = form.querySelector('button');
    const progress = form.querySelector('[data-progress]');
    if (button.disabled) return;
    button.disabled = true;
    section.setAttribute('aria-busy', 'true');
    progress.textContent = 'Consultando disponibilidade BR…';
    try {
        const response = await fetch(form.action, {
            method: 'POST', body: new FormData(form), credentials: 'same-origin',
            headers: { 'X-Availability-Fragment': 'true' }, signal: AbortSignal.timeout(15000)
        });
        if (!response.ok) throw new Error('lookup');
        const documentFragment = new DOMParser().parseFromString(await response.text(), 'text/html');
        const result = documentFragment.getElementById(section.id);
        if (!result) throw new Error('fragment');
        section.replaceWith(result);
        result.querySelector('button')?.focus();
    } catch {
        progress.textContent = 'A consulta falhou. Dados anteriores preservados; informação atual desconhecida. Recarregue a página antes de tentar novamente.';
        section.removeAttribute('aria-busy');
        button.disabled = false;
    }
});
