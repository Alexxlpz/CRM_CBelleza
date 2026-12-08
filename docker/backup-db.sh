#!/bin/sh
# Copia de seguridad de la base de datos de Cuquora (en el servidor, junto al docker-compose.yml):
#   sh docker/backup-db.sh   ->  backups/cuquora-AAAA-MM-DD_HHMM.sql.gz
# Solo guarda la copia si pg_dump termina bien y el archivo está completo; si no, sale con error (código 1) y no
# borra ninguna copia antigua. Se borran las de más de 30 días, pero siempre se conservan las 7 más recientes.
#
# Segunda copia en otro disco o carpeta (recomendado: si se rompe el disco, se pierden las dos):
#   BACKUP_COPY_DIR=/volume1/copias/cuquora sh docker/backup-db.sh
#
# Cifrada (recomendado: lleva fichas técnicas, alergias y fotos de tratamientos, que son datos de salud). Con un fichero
# de clave, la copia sale cifrada con openssl (AES-256) como cuquora-AAAA-MM-DD_HHMM.sql.gz.enc y nunca se escribe en
# claro en el disco:
#   BACKUP_KEY_FILE=/volume1/claves/cuquora-copias.key sh docker/backup-db.sh
# Crear la clave una vez:  openssl rand -base64 48 > /volume1/claves/cuquora-copias.key && chmod 600 /volume1/claves/cuquora-copias.key
# Guárdala fuera de la carpeta de copias y apunta su contenido en un gestor de contraseñas: sin ella, las copias
# cifradas no se pueden abrir. Sin BACKUP_KEY_FILE la copia sale como siempre, sin cifrar (.sql.gz).
#
# Cada noche a las 3:00:
#   - Synology: Panel de control > Programador de tareas > Crear > Tarea programada > Script definido por el usuario,
#     usuario root, y en «Ejecutar comando»:  cd /ruta/a/cuquora && sh docker/backup-db.sh
#     En «Configuración de tareas», marca «Enviar detalles de ejecución por correo electrónico» y
#     «Enviar detalles de ejecución solo cuando el script termine de forma anormal».
#   - Linux: «crontab -e» ->  0 3 * * * cd /ruta/a/cuquora && sh docker/backup-db.sh
#
# Restaurar (con la app parada: docker compose stop app):
#   gunzip -c backups/cuquora-....sql.gz | docker exec -i crm_cbelleza_db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
# Una copia cifrada (.sql.gz.enc), con la misma clave:
#   openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass file:/volume1/claves/cuquora-copias.key \
#       -in backups/cuquora-....sql.gz.enc | gunzip | docker exec -i crm_cbelleza_db sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
set -eu
cd "$(dirname "$0")/.."

KEEP_DAYS=30
KEEP_MIN=7
DB_CONTAINER=crm_cbelleza_db

fail() {
    echo "ERROR en la copia de seguridad: $*" >&2
    exit 1
}

# Cifrado opcional: con BACKUP_KEY_FILE la copia pasa por openssl antes de tocar el disco
CIPHER="-aes-256-cbc -pbkdf2 -iter 200000"
if [ -n "${BACKUP_KEY_FILE:-}" ]; then
    [ -r "$BACKUP_KEY_FILE" ] && [ -s "$BACKUP_KEY_FILE" ] \
        || fail "no se puede leer la clave $BACKUP_KEY_FILE (o está vacía). No se ha guardado copia."
    command -v openssl > /dev/null || fail "falta openssl para cifrar la copia. No se ha guardado copia."
    # shellcheck disable=SC2086
    echo prueba | openssl enc $CIPHER -pass "file:$BACKUP_KEY_FILE" > /dev/null 2>&1 \
        || fail "este openssl no admite $CIPHER (hace falta OpenSSL 1.1.1 o posterior). No se ha guardado copia."
    ext="sql.gz.enc"
else
    ext="sql.gz"
fi

# Lo que hay dentro de la copia, ya descomprimido (descifrándolo antes si va cifrada)
plain() {
    if [ -n "${BACKUP_KEY_FILE:-}" ]; then
        # shellcheck disable=SC2086
        openssl enc -d $CIPHER -pass "file:$BACKUP_KEY_FILE" -in "$1" | gzip -dc
    else
        gzip -dc "$1"
    fi
}

mkdir -p backups
stamp=$(date +%F_%H%M)
file="backups/cuquora-$stamp.$ext"
part="backups/.cuquora-$stamp.$ext.part"
status="backups/.cuquora-$stamp.status"
trap 'rm -f "$part" "$status"' EXIT

# En una tubería «pg_dump | gzip» el error de pg_dump se pierde: se apunta su código de salida aparte
{
    if docker exec "$DB_CONTAINER" sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner --clean --if-exists'; then
        echo 0 > "$status"
    else
        echo $? > "$status"
    fi
} | gzip | {
    if [ -n "${BACKUP_KEY_FILE:-}" ]; then
        # shellcheck disable=SC2086
        openssl enc $CIPHER -salt -pass "file:$BACKUP_KEY_FILE"
    else
        cat
    fi
} > "$part"

code=$(cat "$status" 2>/dev/null || echo "desconocido")
[ "$code" = "0" ] || fail "pg_dump ha fallado (código $code). No se ha guardado copia ni se ha borrado ninguna."
# Se comprueba leyendo la copia tal como se guarda: si va cifrada, también que la clave la abre
plain "$part" > /dev/null 2>&1 || fail "la copia está dañada o no se puede descifrar. No se ha borrado ninguna copia."
plain "$part" 2>/dev/null | tail -n 20 | grep -q "PostgreSQL database dump complete" \
    || fail "la copia está incompleta (falta el final de pg_dump). No se ha borrado ninguna copia."
mv "$part" "$file"
echo "Copia guardada en $file ($(du -h "$file" | cut -f1))$([ -n "${BACKUP_KEY_FILE:-}" ] && echo ', cifrada')"

# Borra las de más de KEEP_DAYS días, pero nunca las KEEP_MIN más recientes
rotate() {
    # Cifradas y sin cifrar juntas: al empezar a cifrar, las antiguas en claro se van borrando a su tiempo
    ls -1 "$1"/cuquora-*.sql.gz "$1"/cuquora-*.sql.gz.enc 2>/dev/null | sort -r | tail -n +$((KEEP_MIN + 1)) | while read -r old; do
        if [ -n "$(find "$old" -mtime +$KEEP_DAYS)" ]; then
            rm -f "$old"
        fi
    done
}
rotate backups

if [ -n "${BACKUP_COPY_DIR:-}" ]; then
    mkdir -p "$BACKUP_COPY_DIR"
    cp "$file" "$BACKUP_COPY_DIR/" || fail "no se ha podido copiar a $BACKUP_COPY_DIR (la copia local sí está en $file)."
    rotate "$BACKUP_COPY_DIR"
    echo "Segunda copia en $BACKUP_COPY_DIR"
fi
