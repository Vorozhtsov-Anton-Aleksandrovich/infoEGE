(() => {
    const root = document.documentElement;
    const key = 'infoege.winter';
    let enabled = true;
    try {
        enabled = localStorage.getItem(key) !== 'off';
    } catch { /* Хранилище отключено в браузере. */ }
    root.classList.toggle('winter', enabled);

    document.addEventListener('DOMContentLoaded', () => {
        const button = document.querySelector('[data-winter]');
        if (!button) return;
        function update() {
            button.setAttribute('aria-pressed', String(enabled));
            button.title = enabled ? 'Выключить зимнюю тему' : 'Включить зимнюю тему';
        }
        update();
        button.addEventListener('click', () => {
            enabled = root.classList.toggle('winter');
            update();
            try {
                localStorage.setItem(key, enabled ? 'on' : 'off');
            } catch { /* Выбор сохранится до перехода на другую страницу. */ }
        });
    });
})();
