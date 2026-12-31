# Subir Cuquora a producción

Lo que hay que hacer a mano (el código ya está preparado). Dominio: `cuquora.com`.

## 1. Cloudflare (dominio cuquora.com, ya comprado en Cloudflare)
1. Cloudflare > Zero Trust > Networks > Tunnels > **Create a tunnel** > tipo **Cloudflared**, nombre `cuquora`.
2. En «Install and run a connector» elige Docker y copia el token (lo que va detrás de `--token`). Va al `.env` del servidor
   como `CLOUDFLARE_TUNNEL_TOKEN` (no lo compartas ni lo subas a git).
3. «Public hostname»: subdominio vacío, dominio `cuquora.com`, servicio **HTTP**, URL **`app:8080`**.
   Añade otro igual con subdominio `www`, o una regla de redirección de `www.cuquora.com` a `https://cuquora.com`.
4. SSL/TLS: **Full (strict)**, y en «Edge Certificates» activa **Always Use HTTPS**.

El servicio `cloudflared` del `docker-compose.yml` arranca solo con `COMPOSE_PROFILES=cloudflare` en el `.env`.
No hace falta abrir puertos en el router ni en el servidor.

## 2. El fichero `.env` del servidor (copia `.env.example`)
- `COMPOSE_PROFILES=cloudflare` y `CLOUDFLARE_TUNNEL_TOKEN=` el token del paso 1.
- `SITE_URL=https://cuquora.com` (con https, sin barra final).
- `REMEMBER_ME_KEY` y `GOOGLE_TOKEN_KEY`: `openssl rand -base64 48` cada una (nuevas, no las de tu equipo).
- `PRODUCT_API_KEY`: `openssl rand -hex 32` (la comparten la app y la API de productos).
- `PRODUCT_API_DB_PASSWORD`: `openssl rand -hex 24`. Es la contraseña del usuario propio de la API de productos en
  PostgreSQL (`productos_api`), que solo puede tocar el esquema `productos`. Lo crea y lo revisa en cada arranque el
  servicio `db-setup` (`docker/postgres/db-setup.sh`), que tarda un segundo y se queda en
  espera, sin hacer nada: así el NAS no marca el proyecto con error por tener un contenedor parado.
- `POSTGRES_PASSWORD`: una contraseña larga nueva. Es la del superusuario de PostgreSQL: solo la usan `db-setup` y la copia de seguridad.
- `APP_DB_PASSWORD`: `openssl rand -hex 24`. Es la contraseña del usuario propio de la app en PostgreSQL (`cuquora_app`),
  dueño solo de las tablas de Cuquora (no es superusuario). Lo crea y lo revisa `db-setup` en cada arranque.
- `LEGAL_OWNER_NAME`, `LEGAL_OWNER_NIF`, `LEGAL_OWNER_ADDRESS` (LSSI).
- `CRM_ADMIN_PORTAL_PATH`, `CRM_ADMIN_PORTAL_EMAIL` (tu correo personal) y `CRM_ADMIN_PORTAL_PASSWORD` (12 caracteres o más): el portal del creador, el único sitio donde se publican las altas de centros y se moderan las reseñas denunciadas. Son obligatorias: sin ellas la app no arranca. La ruta no la enlaces ni la pegues en ningún sitio.
- `SEED_DEMO_DATA=false` y **sin** `SPRING_PROFILES_ACTIVE`, `COOKIE_SECURE` ni `FORWARD_HEADERS_STRATEGY` (los valores de producción ya vienen por defecto).

## 3. Correo (Brevo)
1. Brevo > Remitentes y dominios: añade `cuquora.com` y copia en Cloudflare DNS los registros SPF, DKIM y DMARC que te da.
2. En el `.env`: `MAIL_HOST=smtp-relay.brevo.com`, `MAIL_USERNAME` y `MAIL_PASSWORD` (clave SMTP), `CRM_FROM_EMAIL=citas@cuquora.com`, `CRM_ADMIN_EMAIL=` el correo donde quieres recibir altas y contacto.

3. Opcional, para recibir lo que te escriban a `citas@cuquora.com`: Cloudflare > Email > **Email Routing**, crea la dirección
   `citas` y que reenvíe a tu correo personal (Cloudflare añade solo sus registros MX). Solo reenvía: los envíos siguen saliendo por Brevo.
   Las respuestas de los clientes a los correos de sus citas no pasan por aquí: van al dueño del centro (Reply-To).

## 4. Google (si usas «Entrar con Google» o Google Calendar)
Google Cloud Console > Credenciales > tu ID de cliente: añade las URI de redirección
`https://cuquora.com/login/oauth2/code/google`, `https://cuquora.com/worker/google-calendar/callback` y
`https://cuquora.com/client/google-calendar/callback`,
y en «Pantalla de consentimiento» el dominio autorizado y los enlaces a `/privacidad` y `/terminos`. Publica la app (sale de «Prueba»).

## 5. Arrancar
```sh
docker compose up -d --build
docker compose logs -f app      # debe decir «Producción: configuración revisada» y «Started»
docker compose ps               # app y product-api «healthy», crm_cbelleza_tunnel en marcha
docker compose logs cloudflared  # debe decir «Registered tunnel connection»
```
Si algo falta en el `.env`, la app no arranca y el log dice qué variable corregir. Los avisos `Producción: …` no paran el arranque, pero conviene resolverlos.

## 6. Después
- Copia de seguridad cada noche: `crontab -e` → `0 3 * * * cd /ruta/a/CRM_CBelleza && sh docker/backup-db.sh` (en el NAS, ver el paso 6 del apartado 7). Si `pg_dump` falla, el script sale con error y no borra ninguna copia. Para guardar también una copia en otro disco: `BACKUP_COPY_DIR=/otra/carpeta sh docker/backup-db.sh`. Para cifrarla: `BACKUP_KEY_FILE=/ruta/a/la/clave` (ver el paso 6 del apartado 7).
- Da de alta tu primer centro desde `/alta-centro`: `CRM_ADMIN_EMAIL` recibe el aviso y lo publicas desde el portal del creador (la ruta de `CRM_ADMIN_PORTAL_PATH`).
- Google Search Console: añade el dominio y envía `https://cuquora.com/sitemap.xml`.
- Imprime de nuevo los carteles con QR: el QR lleva la dirección de `SITE_URL`.
- Para actualizar con git: `git pull` y `docker compose up -d --build` (las migraciones de Flyway se aplican solas al arrancar).
- **Nunca** `docker compose down -v`: la `-v` borra el volumen de la base de datos.
- `cloudflared` va con versión fija en el `docker-compose.yml`. Para actualizarlo, cambia el número por uno de
  https://github.com/cloudflare/cloudflared/releases y vuelve a construir.
- Restaurar una copia de seguridad deja las tablas a nombre de `POSTGRES_USER`: al volver a arrancar, `db-setup` se las
  devuelve a `cuquora_app` y `productos_api` (por eso la app espera a que `db-setup` termine bien).

## 7. En el NAS UGREEN (sin git ni SSH)
Así está montado cuquora.com: todo se hace desde la interfaz de UGOS. Los nombres de los botones pueden cambiar según su versión.
1. Copia al NAS `pom.xml`, `src/`, `Dockerfile`, `docker-compose.yml`, `docker/` y `product-api/` (sin su `target/`).
   El `Dockerfile` solo compila `pom.xml` y `src/`; el de `product-api/`, lo suyo.
   No hace falta `target/`, `.git`, `.idea` ni `documentación/`.
2. El `.env` del NAS es tu `.env.production` renombrado a `.env`, con `COMPOSE_PROFILES=cloudflare`, `CLOUDFLARE_TUNNEL_TOKEN`,
   `PRODUCT_API_KEY`, `PRODUCT_API_DB_PASSWORD` y `APP_DB_PASSWORD`. Si el NAS ya tiene su `.env`, añádele la línea
   `APP_DB_PASSWORD=` de tu `.env.production` antes de construir: sin ella, el proyecto no arranca y lo dice.
3. Los datos de PostgreSQL van en `/volume1/docker-storage/cuquora/postgres` (lo dice `docker-compose.yml`).
4. Si es una versión nueva, cambia antes el número de `image: cuquora-app:…` en `docker-compose.yml` (el de `<version>`
   de `pom.xml`, sin `-beta`), y el de `image: cuquora-product-api:…` si ha cambiado `product-api/` (el de
   `product-api/pom.xml`). Si la imagen ya existe, el NAS no vuelve a compilar y arranca la versión vieja sin
   avisar; si ya pasó, borra esa imagen en Docker > Imagen y vuelve a desplegar. En el NAS se usa el mismo
   `docker-compose.yml` que en cualquier otro servidor (ya no hay `docker-compose-NAS.yml`).
   Después, Docker > Proyecto > el de Cuquora y vuelve a desplegarlo, **sin** marcar «Descargar la última imagen». La primera vez baja todas las dependencias de Maven; las
   siguientes, mientras no cambie ningún `pom.xml`, se las saltan y solo compilan el código (mucho más rápido). Para cambiar solo el `.env` (por ejemplo `CRM_FROM_EMAIL`), edítalo y vuelve a construir.
5. Mira el registro de la app («Producción: configuración revisada» y «Started») y el de `cloudflared` («Registered tunnel connection»).
6. Copia de seguridad cada noche. **Por confirmar en UGOS**: hace falta una tarea programada que ejecute el comando de abajo;
   si tu versión no la ofrece, haz la copia a mano como en el paso 1 del apartado 8 y descarga el archivo.
   Primero, una sola vez, crea la clave para cifrarlas (las copias llevan fichas técnicas, alergias y fotos de
   tratamientos, que son datos de salud), en tu equipo:
   `openssl rand -base64 48 > cuquora-copias.key`. Súbela al NAS a `/volume1/claves/`, una carpeta que solo pueda leer tu usuario
   y que no sea la de las copias.
   Copia su contenido en tu gestor de contraseñas, **junto con el `.env` del NAS**: sin la clave las copias cifradas no
   se pueden abrir, y sin `GOOGLE_TOKEN_KEY` hay que volver a conectar todos los Google Calendar.
   Usuario `root`, cada día a las 3:00, y en «Ejecutar comando»:
   `cd /ruta/a/cuquora && BACKUP_KEY_FILE=/volume1/claves/cuquora-copias.key BACKUP_COPY_DIR=/ruta/a/otra/carpeta sh docker/backup-db.sh`
   (mejor una carpeta de otro volumen o de un disco USB; también vale una carpeta que ya copies a otro sitio).
   Si la tarea permite avisar por correo cuando falla, actívalo (el script sale con error si la copia no se hace).
   Pruébala una vez a mano y mira que aparezca el
   `.sql.gz.enc` en `backups/`. Cómo restaurar una copia cifrada: al principio de `docker/backup-db.sh`.

## 8. Pasar de la 0.10.0 a la 0.12.0 (NAS UGREEN, por la interfaz gráfica)
Los nombres de los botones pueden cambiar según la versión de UGOS.
1. **Copia de seguridad antes de nada.** Docker > Contenedor > `crm_cbelleza_db` > Terminal:
   `pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner --clean --if-exists > /var/lib/postgresql/data/antes-0.12.0.sql`
   y después `tail -n 5 /var/lib/postgresql/data/antes-0.12.0.sql`: tiene que decir «PostgreSQL database dump complete».
   Las migraciones V37 a V51 no se deshacen: para volver a la 0.10.0 hace falta esta copia.
2. Docker > Proyecto > el de Cuquora > **Detener**. No lo elimines ni toques `/volume1/docker-storage/cuquora/postgres`.
3. En la carpeta del proyecto, cambia el nombre de `src` a `src-0.10.0` y sube `pom.xml`, `Dockerfile`, `.dockerignore`,
   `docker-compose.yml`, `src/`, `docker/` y `product-api/` (sin `target/`), reemplazando lo que haya.
4. En el `.env` del NAS añade `CRM_ADMIN_PORTAL_PATH`, `CRM_ADMIN_PORTAL_EMAIL` y `CRM_ADMIN_PORTAL_PASSWORD`, copiadas de
   `.env.production`. **No sustituyas el `.env` entero**: `POSTGRES_PASSWORD` y `GOOGLE_TOKEN_KEY` tienen que ser las de allí.
5. En la configuración del proyecto comprueba que pone `image: cuquora-app:0.12.0` y vuelve a desplegarlo **sin** marcar
   «Descargar la última imagen»: las imágenes de Cuquora no están en internet, se compilan en el NAS.
6. Registro de `crm_cbelleza_app`: «Producción: configuración revisada», «Portal del creador activo» y «Started».
   Entra en `https://cuquora.com` y en el portal: tiene que llegarte el código por correo. Si todo va bien, borra `src-0.10.0`.
