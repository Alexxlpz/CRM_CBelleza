/*
 * «Revisa tu correo» (client/verify-email.html).
 * - El código es un solo <input>: se puede pegar entero y el móvil lo ofrece desde el correo o el SMS
 *   (autocomplete="one-time-code"). Aquí se pinta como 6 casillas y se queda solo con las cifras.
 * - Al escribir la última cifra se envía solo (sin pulsar «Confirmar»).
 * - Si el código estaba mal, las casillas tiemblan una vez y el campo queda vacío para escribirlo otra vez.
 * - «Reenviar código» espera la cuenta atrás que manda el servidor (data-resend-in, en segundos).
 */
(function () {
    'use strict';

    function initCode() {
        var field = document.querySelector('.code-field');
        var input = document.getElementById('codeInput');
        var form = document.getElementById('codeForm');
        if (!field || !input || !form) return;

        var length = parseInt(field.getAttribute('data-length'), 10) || 6;
        var slots = field.querySelectorAll('.code-slot');
        var submit = document.getElementById('codeSubmit');
        var sent = false;
        field.classList.add('is-enhanced');

        function paint() {
            var value = input.value;
            var active = Math.min(value.length, length - 1);
            slots.forEach(function (slot, i) {
                slot.textContent = value.charAt(i);
                slot.classList.toggle('is-active', i === active);
            });
        }

        function send() {
            if (sent) return;
            sent = true;
            field.classList.add('is-checking');
            if (submit) {
                submit.disabled = true;
                var label = submit.querySelector('span');
                if (label) label.textContent = 'Comprobando…';
            }
            form.submit();
        }

        input.addEventListener('input', function () {
            var digits = input.value.replace(/\D/g, '').slice(0, length);
            if (digits !== input.value) input.value = digits;
            field.classList.remove('is-wrong');
            paint();
            if (digits.length === length) send();
        });
        // El cursor siempre al final: las casillas se rellenan en orden
        ['focus', 'click', 'keyup'].forEach(function (type) {
            input.addEventListener(type, function () {
                var end = input.value.length;
                if (input.selectionStart !== end) input.setSelectionRange(end, end);
            });
        });
        input.addEventListener('focus', function () { field.classList.add('is-focused'); paint(); });
        input.addEventListener('blur', function () { field.classList.remove('is-focused'); });
        form.addEventListener('submit', function (event) {
            if (input.value.replace(/\D/g, '').length !== length) {
                event.preventDefault();
                input.focus();
                return;
            }
            sent = true;
        });

        if (field.classList.contains('is-wrong')) {
            field.classList.add('is-shaking');
            setTimeout(function () { field.classList.remove('is-shaking'); }, 400);
        }
        paint();
        input.focus();
    }

    function initResend() {
        var button = document.getElementById('resendButton');
        if (!button) return;
        var label = button.querySelector('[data-resend-label]');
        var left = parseInt(button.getAttribute('data-resend-in'), 10) || 0;

        function tick() {
            if (left <= 0) {
                button.disabled = false;
                if (label) label.textContent = 'Reenviar código';
                return;
            }
            button.disabled = true;
            var minutes = Math.floor(left / 60);
            var seconds = String(left % 60).padStart(2, '0');
            if (label) label.textContent = 'Reenviar en ' + minutes + ':' + seconds;
            left -= 1;
            setTimeout(tick, 1000);
        }
        tick();
    }

    document.addEventListener('DOMContentLoaded', function () {
        initCode();
        initResend();
    });
})();
