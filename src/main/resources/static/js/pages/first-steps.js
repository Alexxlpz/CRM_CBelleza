// «Primeros pasos» del panel (worker/fragments/first-steps.html). Cuando el servidor apunta que se ha copiado el enlace
// (evento de app.js tras data-copy-notify), el paso sale sin recargar y queda un aviso con «dónde ponerlo».
(function () {
    'use strict';

    const card = document.getElementById('primeros-pasos');
    if (!card) return;

    card.addEventListener('cuquora:copy-notified', event => {
        const step = event.target.closest('[data-step="link"]');
        if (!step) return;
        // Un momento para que se lea «Copiado» en el botón
        setTimeout(() => {
            step.remove();
            const left = card.querySelectorAll('.first-step').length;
            if (left === 0) {
                card.remove();
                return;
            }
            document.getElementById('firstStepsCount').textContent =
                left === 1 ? 'Te queda 1 paso' : `Te quedan ${left} pasos`;
            const progress = card.querySelector('progress');
            progress.value = progress.max - left;
            const status = document.getElementById('firstStepsStatus');
            status.replaceChildren(document.getElementById('firstStepsCopied').content.cloneNode(true));
            // El botón que tenía el foco ya no está
            status.focus({ preventScroll: true });
        }, 1200);
    });
})();
