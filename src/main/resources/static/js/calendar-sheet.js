// «Añadir al calendario» (fragments/calendar-sheet.html): sin JS el enlace descarga el .ics; aquí se deja elegir también
// Google Calendar, que en Android no abre los .ics descargados. Lo usan «Mis citas» y «Tu próxima cita» en Centros.
(() => {
    const sheet = document.getElementById('calendarModal');
    if (!sheet) return;
    const google = document.getElementById('calendarModalGoogle');
    const file = document.getElementById('calendarModalFile');
    const status = document.getElementById('calendarModalStatus');
    // Google Calendar se abre en otra pestaña: la hoja ya no hace falta
    google.addEventListener('click', () => Cuquora.closeModal('calendarModal'));
    // El archivo se descarga sin que se vea nada en la página: la hoja se queda y dice qué hacer
    file.addEventListener('click', () => {
        status.textContent = 'Archivo descargado. Ábrelo para guardar la cita.';
    });
    document.querySelectorAll('a[data-calendar-google]').forEach(link => link.addEventListener('click', e => {
        e.preventDefault();
        google.href = link.dataset.calendarGoogle;
        file.href = link.href;
        document.getElementById('calendarModalContext').textContent = link.dataset.calendarTitle || '';
        status.textContent = '';
        Cuquora.openModal('calendarModal');
    }));
})();
