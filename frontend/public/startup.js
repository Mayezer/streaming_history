// A plain GET still works without this helper. Preserve filters when the main bundle fails.
document.querySelector('form.boot-message')?.addEventListener('submit', event => {
  event.preventDefault();
  window.location.reload();
});
