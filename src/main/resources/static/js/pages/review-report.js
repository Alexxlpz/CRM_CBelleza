// Reseñas del centro: «Denunciar» abre un solo modal que se rellena con la reseña del botón pulsado.
const reportForm = document.getElementById('reportReviewForm');
document.querySelectorAll('[data-report-review]').forEach(button => button.addEventListener('click', () => {
    const rating = Number(button.dataset.rating);
    reportForm.reset();
    reportForm.action = `/worker/reviews/${encodeURIComponent(button.dataset.id)}/report`;
    document.getElementById('reportReviewAuthor').textContent = button.dataset.author;
    document.getElementById('reportReviewStars').className = `stars stars--h${rating * 2}`;
    document.getElementById('reportReviewRating').textContent = rating === 1 ? '1 de 5 estrellas' : `${rating} de 5 estrellas`;
    const comment = document.getElementById('reportReviewComment');
    comment.textContent = button.dataset.comment || 'Sin comentario, solo la nota.';
    comment.classList.toggle('is-empty', !button.dataset.comment);
    Cuquora.openModal('reportReviewModal');
    document.getElementById('reportReviewReason').focus();
}));
