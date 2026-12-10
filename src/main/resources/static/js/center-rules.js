// Normas del centro (client/fragments/center-rules.html): en el móvil, si pasan de 4 líneas, se recortan y el botón
// «Ver todas las normas» las despliega. En pantallas anchas se ven enteras y el botón no sale.
(function () {
    const mobile = window.matchMedia('(max-width: 768px)');

    function setup(text, toggle) {
        const label = toggle.querySelector('span');
        let expanded = false;

        function update() {
            text.classList.remove('is-collapsed');
            if (!mobile.matches || expanded) {
                toggle.hidden = !expanded || !mobile.matches;
                return;
            }
            text.classList.add('is-collapsed');
            // Si el texto cabe en las 4 líneas, no hace falta el botón
            const overflows = text.scrollHeight > text.clientHeight + 1;
            text.classList.toggle('is-collapsed', overflows);
            toggle.hidden = !overflows;
        }

        toggle.addEventListener('click', () => {
            expanded = !expanded;
            toggle.setAttribute('aria-expanded', String(expanded));
            label.textContent = expanded ? 'Ver menos' : 'Ver todas las normas';
            update();
        });
        mobile.addEventListener('change', update);
        update();
    }

    document.querySelectorAll('[data-rules-text]').forEach(text => {
        const toggle = text.parentElement.querySelector('[data-rules-toggle]');
        if (toggle) setup(text, toggle);
    });
})();
