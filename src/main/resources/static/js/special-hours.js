/*
 * «Ajustes → Centro → Días con horario especial»: enseña las horas solo si el día abre, el segundo tramo con
 * «Jornada partida», no deja que «Hasta» sea anterior a «Día» y abre la ventana de días que ya tenían horario especial. Los campos escondidos se deshabilitan para que no
 * se envíen. El servidor vuelve a validarlo todo (OpeningHoursService.parseSpecialDays).
 */
document.addEventListener('DOMContentLoaded', () => {
    'use strict';
    const form = document.querySelector('[data-special-form]');
    if (!form) return;
    const times = form.querySelector('[data-special-times]');
    const second = form.querySelector('[data-special-second]');
    const split = form.querySelector('[data-special-split]');
    const closed = form.querySelector('[data-special-closed]');
    const from = form.querySelector('#specialFrom');
    const to = form.querySelector('#specialTo');

    const enable = (element, on) => {
        element.hidden = !on;
        element.querySelectorAll('select').forEach(field => { field.disabled = !on; });
    };

    function render() {
        const open = !closed.checked;
        enable(times, open);
        split.disabled = !open;
        enable(second, open && split.checked);
    }

    // Si cambia las fechas, lo que aceptó en la ventana de días que coinciden ya no vale
    const forgetOverlap = () => form.querySelector('[data-overlap-accepted]')?.remove();
    [from, to].forEach(field => field.addEventListener('change', forgetOverlap));

    // Algún día ya tenía horario especial: la ventana «Aceptar / Cancelar» se abre sola
    if (document.getElementById('specialOverlapModal')) {
        Cuquora.openModal('specialOverlapModal');
        // Si la lista no cabe: barrita de desplazamiento propia (la del navegador se esconde sola en el móvil)
        // y la lista se difumina abajo mientras quede algo por ver
        const box = document.querySelector('.special-overlap-scroll');
        const list = box.querySelector('.special-overlap-list');
        const bar = box.querySelector('.special-overlap-bar');
        const thumb = bar.querySelector('.special-overlap-thumb');
        const thumbHeight = () => Math.max(28, list.clientHeight * list.clientHeight / list.scrollHeight);
        const update = () => {
            const room = list.scrollHeight - list.clientHeight;
            box.classList.toggle('is-scrollable', room > 1);
            box.classList.toggle('has-more', room > 1 && list.scrollTop < room - 4);
            if (room <= 1) return;
            const height = thumbHeight();
            thumb.style.height = height + 'px';
            thumb.style.transform = 'translateY(' + (list.scrollTop / room) * (list.clientHeight - height) + 'px)';
        };
        // Arrastrar la barrita o pulsar en el carril mueve la lista
        const scrollTo = (clientY, grabOffset) => {
            const rect = bar.getBoundingClientRect();
            const track = rect.height - thumbHeight();
            const ratio = track > 0 ? (clientY - rect.top - grabOffset) / track : 0;
            list.scrollTop = Math.min(1, Math.max(0, ratio)) * (list.scrollHeight - list.clientHeight);
        };
        bar.addEventListener('pointerdown', event => {
            const thumbRect = thumb.getBoundingClientRect();
            const onThumb = event.clientY >= thumbRect.top && event.clientY <= thumbRect.bottom;
            const grabOffset = onThumb ? event.clientY - thumbRect.top : thumbHeight() / 2;
            scrollTo(event.clientY, grabOffset);
            bar.setPointerCapture(event.pointerId);
            bar.classList.add('is-dragging');
            const move = moveEvent => scrollTo(moveEvent.clientY, grabOffset);
            const stop = () => {
                bar.classList.remove('is-dragging');
                bar.removeEventListener('pointermove', move);
                bar.removeEventListener('pointerup', stop);
                bar.removeEventListener('pointercancel', stop);
            };
            bar.addEventListener('pointermove', move);
            bar.addEventListener('pointerup', stop);
            bar.addEventListener('pointercancel', stop);
            event.preventDefault();
        });
        list.addEventListener('scroll', update, { passive: true });
        window.addEventListener('resize', update);
        requestAnimationFrame(update);
    }

    form.querySelectorAll('input[name="closed"]').forEach(radio => radio.addEventListener('change', render));
    split.addEventListener('change', render);
    from.addEventListener('change', () => {
        to.min = from.value || to.min;
        if (to.value && from.value && to.value < from.value) to.value = '';
    });
    render();
});
