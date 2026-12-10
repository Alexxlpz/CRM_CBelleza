# Registro de cambios

Todos los cambios importantes de Cuquora se apuntan en este archivo.

El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/)
y las versiones siguen [Versionado Semántico](https://semver.org/lang/es/).

## Cómo numeramos las versiones

Mientras Cuquora esté en beta, las versiones son `0.x.y-beta`:

- **`0.x.0`** (sube la x): funcionalidades nuevas o cambios que se notan en la web.
- **`0.x.y`** (sube la y): arreglos y retoques pequeños, sin funcionalidad nueva.
- **`1.0.0`**: la primera versión estable, cuando Cuquora se abra al público en cuquora.com.

Al sacar una versión:

1. Pasa lo de «Sin publicar» a una sección nueva con su número y la fecha.
2. Pon el mismo número en `<version>` de `pom.xml` y, sin `-beta`, en `image: cuquora-app:…` de `docker-compose.yml` (si no cambia, Container Manager del NAS no vuelve a compilar).
3. Haz el commit y una etiqueta: `git tag -a v0.10.1-beta -m "Cuquora 0.10.1-beta"`.

## [Sin publicar]

### Añadido

- **Normas del centro.** En «Mi Centro» → Reservas, el dueño escribe lo que sus clientas deben saber antes de venir: con cuánta antelación avisar si no pueden ir, llegar unos minutos antes, venir sin esmalte, cómo se paga… (hasta 500 caracteres; se respetan los saltos de línea). Salen en la ficha pública del centro, entre la carta y las opiniones, y en la reserva, justo encima del botón de pedir cita. En el móvil, si pasan de 4 líneas, se ven recortadas con «Ver todas las normas» para desplegarlas. El resto del equipo las ve en el mismo apartado, sin poder cambiarlas, para explicarlas por teléfono. Si se deja vacío, no sale nada. Migración V39.
- **«Confirmo» y «No puedo ir» en el recordatorio.** El correo de las 24 h antes de la cita trae los dos botones. Llevan a una página con la cita (tratamiento, día y hora, quién la atiende, dirección y teléfono del centro) donde se pulsa otra vez: los antivirus de algunos correos abren los enlaces solos y así no anulan nada por su cuenta. No hace falta iniciar sesión, así que sirve también a las clientas que dio de alta el centro sin cuenta. «Confirmo que voy» queda marcado en la agenda («Ha confirmado que viene», y un icono verde junto a la hora en la semana) y en «Hoy» del panel; si no contesta, sale «Recordatorio enviado: aún no ha contestado», para saber a quién llamar. «No puedo ir» anula la cita como si lo hiciera desde «Mis citas»: el centro recibe el aviso de siempre y el hueco queda libre. Si el centro cambia la cita de hora, la respuesta deja de valer y la hora nueva tiene su propio recordatorio; el enlace del correo anterior lleva a la cita con la hora nueva y la de antes. Pasada la hora de la cita, la página solo dice qué fue de ella y el teléfono del centro: ni el tratamiento ni la hora, por si el correo se reenvía. Migración V38.
- **«Añadir al calendario» para la clienta.** En «Mis citas», junto a la fecha de cada cita confirmada, y en «Tu próxima cita» del buscador de Centros, un enlace abre una hoja con «Google Calendar» (el evento ya relleno con el tratamiento, el centro, la dirección, quién la atiende y cómo cambiarla) y «Apple, Outlook u otro calendario» (archivo `.ics` con aviso una hora antes; tras descargarlo, la hoja dice «Archivo descargado. Ábrelo para guardar la cita.»). Los correos de cita confirmada, creada por el centro, cambiada de hora (por el centro o por ella) y de propuesta aceptada llevan el mismo `.ics` adjunto y el enlace de Google. Si abre el `.ics` nuevo tras un cambio de hora, su calendario actualiza la cita en vez de duplicarla; lo añadido con el enlace de Google no se puede actualizar, así que el correo le recuerda borrar la de antes. Al anular una cita confirmada (ella o el centro) se le recuerda borrarla del calendario. A la clienta sin cuenta, dada de alta por el centro, el correo y el evento le dan el teléfono del centro en vez de «Mis citas», donde no puede entrar. Quien tiene Google Calendar conectado en su perfil ve «En tu Google Calendar» (solo si la copia se ha hecho; si no, sigue el enlace) y no recibe el archivo, porque allí ya se añade sola.
- **«WhatsApp» junto al teléfono de la clienta** en su ficha, en el detalle de la cita de la agenda y, como botones «Llamar» y «WhatsApp», en «Hoy» y en «Por aprobar». Abre su chat con un mensaje que dice para qué se le escribe, para completarlo y enviarlo desde el WhatsApp del centro: «Te esperamos mañana a las 11:00 en Centro Histórico para tu Manicura rusa», «hemos recibido tu solicitud de…», «tu cita de… pasa al jueves 10 de diciembre a las 12:30. ¿Te viene bien?», «Sentimos tener que anular tu cita…» o «no podemos atenderte a la hora que pediste». Desde la ficha habla de su próxima cita en el centro; si no tiene, solo saluda. Es un enlace `wa.me`: gratis, sin API ni bot. Si el número no lleva prefijo se usa el del país del centro; sin un número válido no sale.
- **La agenda dice si la clienta se ha enterado.** Tras crear, mover, anular o rechazar una cita sale arriba una franja: «Le hemos enviado un correo» con «Avisar también por WhatsApp», o, si no tiene correo, «No tiene correo: no le ha llegado ningún aviso» con «Avisar por WhatsApp». WhatsApp no se abre solo; la franja se cierra con la × o al elegir otro día. Las confirmaciones de anular y mover ya no prometen un aviso que no va a llegar.
- **Aviso al cambiar el horario del centro o de un profesional.** Si el horario nuevo deja fuera citas por venir, no se guarda todavía: sale la lista (clienta, día, hora y profesional) y «Guardar igualmente». Al confirmar, las solicitudes que quedan fuera se rechazan y la clienta recibe el aviso de que el centro ha cambiado su horario; las horas propuestas que quedan fuera se quitan de la propuesta, y las citas confirmadas siguen en la agenda para moverlas o llamar. Si no queda nada fuera, se guarda como antes.
- **«Primeros pasos» sugiere aceptar las citas automáticamente.** Mientras el centro las tenga apagadas, la dueña ve bajo los tres pasos «¿Quieres que las citas se confirmen solas, sin esperar a que las apruebes? Actívalo en Ajustes», que lleva a Ajustes → Reservas. El equipo no lo ve y desaparece al activarlas o cuando se va la tarjeta.
- **Consentimiento para la ficha técnica** (datos de salud, art. 9 RGPD). La clienta con cuenta lo da ella misma al reservar por primera vez en un centro, con una casilla opcional con el nombre del centro; no se le vuelve a preguntar allí. Si no lo ha dado, en su ficha el equipo ve la casilla «La clienta ha dado su consentimiento» y sin marcarla no se guarda nada escrito (lo frena el navegador y también el servidor). Se apunta quién y cuándo («por ella misma al reservar» o el nombre de quien la atiende). Las clientas sin cuenta, dadas de alta por el centro, lo dan en el propio centro y no llevan casilla. Su perfil enseña «Tu ficha en los centros» con los centros a los que se lo ha dado; para retirarlo o borrar datos se habla con el centro (no hay botón, para que nada se borre por error). Las fichas antiguas con datos y sin consentimiento de clientas con cuenta enseñan un aviso, sin borrar nada. «Descargar mis datos» incluye la fecha del consentimiento.
- **Denunciar una reseña.** En «Reseñas», el dueño del centro puede denunciar una reseña con insultos, datos de otras personas o algo que no pasó: «Denunciar» abre una ventana con la reseña citada (quién, estrellas y comentario) donde cuenta el motivo en una frase. Sigue publicada mientras tanto y administración recibe un correo con el enlace a `/admin/resenas/{id}` (pide la sesión de la cuenta de administración), desde donde la oculta o la deja publicada. Una reseña oculta no sale en la ficha pública ni cuenta en la nota del centro ni en la de cada profesional; el equipo la sigue viendo, marcada «Oculta por Cuquora». Migración V37.
- **«Anular» un canje de puntos** hecho por error, en la tarjeta de puntos de la ficha de la clienta: vuelven los puntos, como al anular una venta. Lo puede hacer todo el equipo.
- **Copias de seguridad cifradas.** Con `BACKUP_KEY_FILE` (un fichero con la clave), `docker/backup-db.sh` guarda la copia cifrada con openssl (`.sql.gz.enc`) sin escribirla nunca en claro en el disco, y comprueba que la clave la abre antes de borrar las antiguas. Sin clave funciona como antes. Cómo crear la clave y restaurar: `docker/DESPLIEGUE.md` y el propio script.
- **Contrato de encargo del tratamiento** (art. 28 RGPD) en `/encargo`, público y enlazado desde los términos y la privacidad: qué datos guarda Cuquora por cuenta del centro, subencargados, seguridad, brechas, datos de salud y fin del servicio. El centro lo acepta al darse de alta (se guarda la versión, la fecha y quién). Los centros que ya existían ven en el panel del dueño un aviso «Falta aceptar el contrato de encargo» con el botón para aceptarlo.

### Cambiado

- **La agenda solo carga las semanas que se ven** (el mes o la semana en pantalla con una semana de margen) en vez de todo el historial del centro, y al cambiar de mes o semana pide el resto. Al recargar, si nada ha cambiado el servidor contesta «sin cambios» (304) y no se repinta. En los datos de prueba, la primera carga pasa de unos 214 KB a 64 KB y cada recarga, de 171 KB a unos 16 KB.
- **En el móvil los campos ya no hacen zoom al tocarlos**: en pantallas táctiles, campos, desplegables y cuadros de texto tienen letra de 16 px (Safari del iPhone acercaba la página con menos). En escritorio no cambia nada.
- **El buscador lleva a la ficha pública**: quien busca sin haber iniciado sesión pasa a `/c/<nombre>` (información, carta, reseñas y «Solicitar cita», que pide entrar) en vez de chocar con la pantalla de inicio de sesión. Con sesión sigue yendo a la ficha con el calendario para reservar.
- **La imagen de la app lleva el número de versión** (`image: cuquora-app:0.10.0` en `docker-compose.yml`): «Construir» en Container Manager del NAS no vuelve a compilar si la imagen ya existe, así que al cambiar el número en cada versión se compila seguro. El Docker local usa su propia imagen (`cuquora-local-app`) para no pisarla.
- **Dependencias revisadas cada semana** con Dependabot (lunes a las 7:00): los dos `pom.xml`, los `Dockerfile` y `docker-compose.yml`. Las versiones menores y los parches llegan juntos y no se proponen saltos de versión mayor de PostgreSQL ni del JDK.
- **Configuraciones de IntelliJ (`.run/`) para las dos máquinas**: usan el intérprete por defecto en vez de `powershell.exe`, así funcionan también en Linux. «Cuquora (dev + contenedores)» enciende antes PostgreSQL y la API de productos con «Solo BD y API de productos (sin la app)» (`docker-compose.intellij.yml`, puertos `127.0.0.1:5433` y `:8092`) y arranca la app con los perfiles `dev,containers` (`application-containers.properties`): se puede depurar contra PostgreSQL y los datos no se borran al reiniciar.
- **La sesión dura una hora y no caduca mientras se usa la web**: al escribir, pulsar o volver a la pestaña, la página avisa al servidor (`/session/keep-alive`) y trae la clave CSRF nueva. Antes eran 30 minutos y una ficha o un resumen largos se perdían al guardar.
- **Una solicitud sin profesional va a quien hace el tratamiento.** Al aceptarla o proponer otra hora sin elegir a nadie, la cita es para quien la acepta si hace ese tratamiento y está libre; si no, para la persona libre que lo hace con menos citas. La agenda preselecciona a esa persona y el panel ya no dice «al aceptarla, contigo» a quien no lo hace. El equipo puede seguir eligiendo a mano a otra persona.
- **Las clientas piden cita como mucho con 6 meses de antelación** (el mes en curso y los seis siguientes, como el calendario de la reserva; `crm.booking.max-months-ahead`). Antes el servidor admitía cualquier fecha. El equipo puede seguir poniendo citas más lejos desde la agenda.
- **Reseñas y cartera de clientes por páginas** (20 reseñas y 24 clientes por página): con todas a la vez la pantalla medía metros en el móvil.
- **Más ligero con muchas citas**: la campana solo se calcula al pintar una página (no al pedir una foto, un JSON o un envío que acaba en redirección) y ya no lee todo el historial del centro; el panel, «Mis citas» y la tarjeta de puntos piden solo las fechas que necesitan; y los vídeos del resumen se sirven por trozos leídos de la base de datos, sin cargar el vídeo entero (hasta 30 MB) en cada parte.
- **Textos**: el contador del panel se llama «Quedan hoy»; la pantalla de la clienta es «Mis citas» en todas partes; sin exclamaciones ni mayúsculas a la inglesa en avisos, correos y botones («Tu cita está confirmada», «Agotado: …. Hay que reponerlo.», «Configurar plantilla»); un día de la agenda con solo citas anuladas o rechazadas dice «Sin citas activas» en vez de «Sin citas este día»; la tarjeta de puntos dice «Le falta 1 punto» y no «Le faltan 1 puntos»; y el resumen del tratamiento avisa de que, si la clienta pide sus datos, también se incluye.
- **Un solo `docker-compose.yml`**: se borra `docker-compose-NAS.yml`, que era una copia sin la versión de la imagen. La API de productos también lleva versión (`image: cuquora-product-api:0.1.0`).
- **Consola H2 en desarrollo** (`/h2-console`, perfil `dev`): daba 404 porque Spring Boot 4 la sacó a su propio módulo (`spring-boot-h2console`). En producción sigue apagada.
- **Los tests usan PostgreSQL 16 de verdad** (Testcontainers, el mismo que producción) en vez de H2. Hace falta tener Docker Desktop abierto al pasar los tests.

### Arreglado

- **La barra de arriba ya no pierde el panel del trabajador en las páginas públicas.** Con la sesión de alguien del equipo, el contrato de encargo («Leer el contrato» del panel), los términos, la privacidad, las cookies, el contacto, el inicio y la ficha pública enseñaban Inicio, Centros, Registra tu Centro y Contacto; ahora enseñan Agenda, Clientes, Tratamientos, Inventario y la campana, como el resto del panel. Clientas y visitantes siguen viendo la barra pública.
- **Sesión caducada con la página abierta**: guardar ya no dice «Tu cuenta no tiene permiso» ni, en la agenda, «No message available». Un formulario vuelve a su página con «Tu sesión había caducado y no se ha guardado. Vuelve a hacerlo.» y, si la sesión caducó con lo escrito aún en pantalla, la página lo dice antes de enviar y ofrece entrar en otra pestaña para guardarlo sin repetirlo.
- **Anular y aceptar a la vez**: si la clienta anulaba justo cuando el centro aceptaba, ella leía «Cita anulada» y la cita quedaba confirmada. Ahora todos los cambios de una cita esperan su turno (bloquean el centro) y el segundo ve la cita ya cambiada.
- **Errores 500 que ahora son un aviso**: «Producto nuevo» con un nombre o una descripción demasiado largos, un precio de más de 10.000 € o una categoría que no es de la lista (valida igual que al editarlo); «Ajustes» con el nombre o la dirección del centro solo con espacios; y «Mis citas» abierta en dos pestañas a la vez (apuntaba dos veces los puntos de la misma cita). Además, una regla que ningún controlador captura vuelve a la página anterior con su mensaje, y los errores 400 y 405 tienen texto propio.
- **Arrastrar una cita en la semana ya no abre «Nueva cita»** al soltarla en un hueco libre del mismo día.
- **La cartera ya no enseña los correos internos** (`cliente_…@cbelleza.local`) de las clientas dadas de alta sin correo, ni las encuentra al buscar por ellos.
- **Un recordatorio que no sale se reintenta**: si falla el correo o el centro ha llegado a su tope diario, se vuelve a probar cada 15 minutos, hasta tres veces. Antes se daba por enviado.
- **Accesibilidad**: cada reseña de «Reseñas» tiene un solo `id`; las fotos de «Ajustes» tienen etiqueta; y en pantallas táctiles los enlaces de texto pequeños (teléfono, WhatsApp, «¿Olvidaste tu contraseña?», el pie y «Ajustes» para volver) tienen más zona para pulsar, sin cambiar de aspecto.
- **Iconos de «Añadir al calendario» y «WhatsApp»**: el subrayado ya no pasa bajo el icono, el de WhatsApp queda a la altura del texto y, en la agenda, WhatsApp baja de línea sin sangría cuando no cabe junto al teléfono.
- **Ficha del cliente en media pantalla**: «Configurar plantilla» y «Darle cita» se quedan a la derecha y son el teléfono, el correo y las etiquetas los que bajan de línea. En el móvil la inicial de la clienta ya no sale estrecha.
- **Tests que fallaban según el orden**: `WorkerPanelTests` dejaba citas de hoy a las 23:30 en la base de datos y, si se ejecutaba antes, rompía los tests de horario y de cabinas. Ahora deshace lo que crea.
- **«Quedan hoy» (antes «Citas hoy») del panel cuadra con la lista «Hoy»**: cuenta lo mismo que enseña la lista (lo que queda del día, las solicitudes que aún se pueden contestar y las de quien no se presentó), sin las citas ya terminadas.
- **Abrir la ficha de una clienta ya no la guarda vacía**: antes, solo con mirarla se creaba una ficha en blanco con «Última edición: ahora». Ahora solo se guarda al pulsar «Guardar», y la base de datos impide dos fichas de la misma clienta en el mismo centro (migración V36, que junta las repetidas quedándose con la que tiene datos).
- **Poner el aviso de stock bajo ya no da error**: se guardaba, pero la página respondía con un error 500 en vez del mensaje «avisará cuando queden…».
- **Textos demasiado largos**: el nombre y la dirección del centro, el nombre del perfil (cliente y equipo), el nombre en el alta manual de clientes, la nota al aprobar, rechazar, proponer o anular una cita y el motivo de un bloqueo tienen un tope (120, 255, 100, 120, 500 y 255 caracteres). Antes un texto más largo daba un error 500; ahora sale un mensaje y los campos no dejan escribir más.
- **Clientes que han borrado su cuenta**: su ficha ya no se puede abrir desde el panel (ni guardarle una ficha, venderle, canjear puntos o «Darle cita»). Sus citas pasadas siguen saliendo como «Cliente eliminado», sin el botón «Ficha del Cliente», y en análisis y reseñas su nombre ya no enlaza a la ficha. Tampoco sale en «Clientes a recuperar».
- **Cerrar el centro o bloquear una agenda ya no deja solicitudes colgadas**: antes, las solicitudes sin responder y las horas propuestas de ese periodo seguían abiertas aunque ya no se pudieran atender. Ahora la agenda avisa de cuántas hay; al confirmar, las solicitudes se rechazan con un aviso al cliente para que pida otra hora y las propuestas pierden las horas bloqueadas (si no les queda ninguna, también se rechazan). Las citas confirmadas siguen impidiendo el bloqueo, como hasta ahora.
- **Bajar las cabinas ya no deja citas sin sitio**: en «Ajustes» no se puede poner menos cabinas que las citas confirmadas que coinciden a la vez en algún momento por venir; el aviso dice el día y la hora para moverlas o anularlas.
- **Datos del centro y del perfil sin comprobar**: en «Ajustes» se podía guardar un correo del centro mal escrito o vacío y una ubicación imposible, y en el perfil (cliente y equipo) un teléfono cualquiera. Ahora se comprueban como en el alta: correo obligatorio y válido, dirección completa, ubicación en el mapa y teléfono con el prefijo del país aparte (+34 612 345 678). Cada dato que no vale sale en rojo debajo de su campo, antes de enviar y también si lo rechaza el servidor (lo escrito no se pierde).
- **Política de privacidad completa**: ahora cuenta también las fotos y vídeos del tratamiento, las reseñas públicas, las compras y los puntos, la ubicación del buscador (no se guarda), la foto del personal y los mapas de OpenStreetMap, cuánto se guarda cada cosa y que desde «Mi Perfil» se pueden descargar los datos y borrar la cuenta. La reseña de quien borra su cuenta sale firmada solo como «Cliente».
- **Alta manual con el teléfono o el correo de alguien de la cartera**: antes abría la ficha de esa otra persona diciendo «Cliente dado de alta». Ahora avisa «Ya tienes a … con ese teléfono» con «Abrir su ficha» o «Dar de alta igualmente» (por si es otra persona de la familia con el mismo número). Desde «Nueva cita» de la agenda pide elegirla en el buscador. Además, el teléfono se guarda con el formato del registro (+34 612 345 678, con el prefijo del país del centro) y el correo tiene que ser válido.

## [0.10.0-beta] - 2026-11-24

### Añadido

- **Primeros pasos para un centro nuevo**: mientras el centro está en revisión o no tiene nada en la carta, el panel del dueño enseña tres dibujos con muñequitos: «Crea tu carta», «Pon tu foto» y «Tus clientas reservan» (con «En revisión» o «Ya sales en el buscador»). Cada uno lleva a su pantalla y se marca en verde cuando está hecho; la tarjeta se va sola al publicarse el centro con algún tratamiento. El resto del equipo solo ve si el centro ya está publicado. La carta vacía enseña el mismo dibujo y un botón «Añadir tratamiento» (antes pedía pulsar un botón que en el móvil no existe).
- **Guía para desarrolladores** (`documentación/desarrolladores.html`): contenedores, entornos, recorrido de una petición, paquetes, modelo de datos, ciclo de vida de una cita, eventos, seguridad, API de productos, migraciones, tests y trampas conocidas, con un diagrama en cada apartado. Documentación, `CLAUDE.md` y `PENDIENTES.md` revisados contra el código el 21 nov 2026.
- **Redes sociales del centro**: el dueño pone Instagram, TikTok, Facebook y su web en Ajustes > Centro (vale el usuario o el enlace entero; solo se aceptan enlaces de esa red). Salen como botones redondos junto a «Cómo llegar» en la ficha del centro, también en la pública, y Google las recibe en los datos de la ficha.
- Editar los tratamientos de la carta: el dueño pulsa «Editar» en cada tratamiento y cambia el nombre, la categoría, la descripción, el precio y la duración. Las citas que ya están pedidas no cambian: guardan su precio y, desde ahora, también su duración, así que alargar un tratamiento no pisa la agenda que ya hay. El precio de carta no puede quedar por debajo de su oferta.
- Ocultar y borrar tratamientos: desde «Editar», «Ocultar de la carta» lo quita de la carta del centro (también la pública), de la reserva y de «Nueva cita» en la agenda, sin tocar sus citas ni el análisis; el filtro «Ocultos» de la carta los enseña al dueño con «Mostrar en la carta». «Borrar» solo está si el tratamiento nunca ha tenido citas; si las tiene, se explica cuántas y se ofrece ocultarlo. Migración V34.
- Editar productos del inventario: en «Ver Info», el dueño cambia el nombre, la categoría, el precio y la descripción de los productos que creó el centro (los del catálogo general no). Las ventas ya hechas guardan su precio.
- Aviso de stock bajo a medida: en «Ver Info» de cada producto, el dueño elige «Avisarme cuando queden N ud o menos». Ese límite lo usan la campana, el contador del panel, la etiqueta «Bajo Stock» y el mensaje al vender. Vacío no avisa, y así empiezan todos los productos, también los que ya había; «Agotado» avisa siempre.
- «Editar datos» en la ficha del cliente: cualquier trabajadora corrige el nombre, el teléfono y el correo de un cliente que dio de alta el centro y que aún no tiene cuenta (ni contraseña ni Google, y que no es cliente de otro centro). Si el correo ya lo usa otra cuenta, se guarda lo demás y se avisa.
- «Por aprobar» en el panel del trabajador, encima de «Hoy»: las solicitudes de cita que esperan respuesta, con el cliente, el tratamiento, quién la haría (o «Sin asignar: al aceptarla, contigo»), su teléfono y los botones Aceptar y Rechazar, sin pasar por la agenda. Rechazar pide confirmación y avisa al cliente. Al responder, la fila se va y bajan los contadores de solicitudes; sin solicitudes, el bloque no sale.
- Tu próxima cita arriba de «Centros» para el cliente: día y hora, tratamiento, centro y profesional, con «Cómo llegar» y «Mis citas (N)». Sin próximas citas, o sin cuenta de cliente, no sale.
- Recién reservada: al pedir una cita se vuelve a «Mis reservas» con un aviso verde con título («Solicitud enviada» o «¡Cita confirmada!») y la cita nueva la primera de «Próximas citas», con borde verde y la etiqueta «Acabas de pedirla».
- Teléfonos que se pulsan para llamar: el del centro en «Mis reservas» y en la ficha del centro, y el del cliente en la agenda, en «Hoy», en «Por aprobar» y en su ficha.
- Alergias en el aviso amarillo de la cita, en la agenda y en «Hoy»: salen de la ficha técnica del cliente, de cualquier campo cuyo nombre hable de alergias (como «Alergias o Sensibilidades» de la plantilla).
- Contraseñas de 8 a 32 caracteres, solo letras (también ñ y tildes), números y símbolos del teclado. Al escribir una contraseña nueva, un contador «12/32» dentro del campo y, si se teclea o se pega algo que no vale (un espacio, un emoji, «€»), no entra y se explica debajo. Antes, una contraseña muy larga daba una página de error. Las contraseñas que ya existen siguen valiendo. Si se envía una contraseña nueva de menos de 8 caracteres, el campo se pone en rojo hasta que llega a 8; no avisa mientras se escribe ni al salir del campo. También en «Mi perfil» y «Mi cuenta», que antes solo avisaban al volver del servidor.
- Publicar o rechazar un centro nuevo pide iniciar sesión con la cuenta de administración: el enlace del correo ya no basta, así que reenviarlo no deja decidir a nadie más. Con otra cuenta, el enlace no lleva a ninguna parte. Al decidir, el enlace deja de valer.
- «Hoy» en el panel del trabajador ya no enseña las citas completadas, solo lo que queda del día, y va en una fila que se desliza de lado en vez de una lista que empuja hacia abajo el resto del panel. Al abrir el panel, la fila empieza en la cita en curso o la siguiente.
- La contraseña del login también admite como mucho 32 caracteres, con el mismo contador. Aquí no se filtran caracteres, para que las contraseñas antiguas con espacios u otros símbolos sigan entrando.
- Permisos del dueño cerrados por defecto: lo que puede hacer todo el equipo está en una sola lista (`TeamRoutes`) y todo lo demás de `/worker/**` es solo del dueño, también lo que se añada en el futuro.

### Cambiado

- **Portada pensada para quien quiere pedir cita**: arriba dice «Pide cita en tu centro de belleza», con «Buscar un centro» como botón principal y «Tengo un centro» al lado (iniciar sesión queda en una línea debajo). Las cifras inventadas (+82 %, 98,6 %…) dejan sitio a tres dibujos con muñequitos: «Busca tu centro», «Elige día y hora» y «Te confirman la cita». Fuera el «CENTRO EJEMPLO» con tratamientos y profesionales de mentira, y los textos ya no hablan de «motor», «bloqueo dinámico» ni «insumos», ni prometen cosas que Cuquora no hace (varias sedes, aparatología, «100 % garantizado»). En el móvil la página pasa de unos 12.500 a 9.000 px.
- **Botones y campos iguales en toda la app**: un solo juego de botones (primario, secundario, suave, peligro, de texto y solo icono, en tres tamaños) que se ve igual en cualquier pantalla; fuera unas 30 clases sueltas que repetían lo mismo con pequeñas diferencias. Los campos de la ficha y del alta de cliente usan el mismo estilo que el resto. Botones y campos ya no salen en Arial: heredan la letra de la página.
- **El aviso «¿Qué tal tu…?» ya no tapa la reserva**: solo sale en «Mis reservas», el buscador de centros y la portada. Mientras la clienta elige día y hora o rellena un formulario no aparece, y queda pendiente para la siguiente de esas pantallas.
- **Distancias en el buscador**: «A 350 m», «A 1,2 km» o «A 23 km» en vez de «A 0.0 km»; a más de 100 km dice «A más de 100 km» (el orden por cercanía no cambia).
- **«Editar tratamiento» en el móvil**: sube desde abajo como los paneles del inventario, con asa, y se desplaza hacia abajo si no cabe; mientras está abierto, la página de detrás no se mueve. Con el teclado abierto, el modal se encaja en lo que queda visible encima y se puede desplazar hasta cualquier campo; el campo que se toca se pone a la vista. Lo mismo para los paneles del inventario y la ficha de producto. Antes «Ocultar de la carta» se salía del recuadro. Lo mismo para «Quién lo hace» y «Poner en oferta».
- **«Mis reservas»**: primero las próximas citas, luego el historial plegado y al final «Mis puntos». En pantallas anchas los puntos van en la columna de la izquierda.
- **Inventario y carta en el móvil**: «Añadir producto» y «Añadir tratamiento» son botones con texto arriba, como en el ordenador. Se quita el «+» flotante, que tapaba la papelera y la etiqueta de stock de la última fila.
- Antes, cualquier producto con 3 unidades o menos salía como «Bajo Stock» y avisaba en la campana; ahora solo avisan los que tienen aviso puesto (ver arriba).
- La ficha del cliente ya no enseña el correo interno (`cliente_…@cbelleza.local`) de los clientes dados de alta sin correo.
- Recordatorio de cita por correo, más claro y sin correos de más: el título dice «Mañana tienes cita» o «Hoy tienes cita», el asunto empieza por el día y la hora («Recordatorio: mañana a las 10:00, Manicura en Centro Histórico») y el botón pasa a «Ver o anular mi cita». Ya no llega justo después del correo de «Cita confirmada» o «Tu cita ha cambiado»: si a la clienta se le avisó de la cita hace menos de 12 horas, espera, y si faltan menos de 2 horas para la cita no se manda. Sin migración.
- Fechas amables en las tarjetas de cita del cliente y en «Por aprobar»: «Hoy · 11:00», «Mañana, lun 16 nov · 09:00» o «vie 20 nov · 10:30» (con el año si no es el de este). Al pasar el ratón se ve la fecha completa; el historial sigue con la fecha entera.
- Si el cliente elige «Cualquiera», la tarjeta dice «Profesional: te la asigna el centro» en vez de «Sin asignar».
- El historial de citas de la ficha del cliente enseña las 6 últimas y «Ver las N citas»; buscar o filtrar busca en todas.
- Al desplegar el historial de citas de la ficha, el mismo botón pasa a «Ver menos» y lo vuelve a plegar a las 6 últimas (si el principio de la lista quedó fuera de la pantalla, sube hasta él).
- «Las mías» / «Todo el centro» en «Hoy» también se puede cambiar cuando no hay citas: cada vista dice lo suyo («Hoy no tienes citas.» o «Hoy no hay citas en el centro.»).
- La trabajadora sin rol de dueño ya no ve el total de las compras del cliente en su ficha, solo cuántas son (igual que el gasto total).
- Fuera la flecha de volver que salía a la izquierda del logo en la cabecera del panel (Clientes, Agenda, Ajustes…): para moverse ya están los apartados de arriba, «Mi Panel» y la miga de pan de cada pantalla.
- «Hoy» en el panel del trabajador: debajo de las cifras, las citas del día por hora con el cliente, el tratamiento, quién la hace, si alguna vez no se presentó y un botón a su ficha. Marca la que está en curso y la siguiente, y aclara las que ya pasaron. «Las mías» / «Todo el centro» elige qué ver: la trabajadora empieza con las suyas y el dueño con todo el centro.
- La barra de arriba del panel lleva Agenda, Clientes, Tratamientos e Inventario (también en el menú del móvil) en vez de los enlaces de la web pública.
- Ficha del cliente: resumen arriba con visitas, gasto total (solo lo ve el dueño; el resto del equipo ve «*****,** €»), última visita y el tratamiento que más repite, y botón «Darle cita», que abre «Nueva cita» de la agenda con ese cliente ya elegido (solo clientes de la cartera del centro).
- «Cómo llegar» abre la ruta hasta el centro en el mapa: un botón al lado de «Compartir» en la ficha del centro (también la pública, sin cuenta), otro a la derecha de «Anular cita» en cada cita próxima de «Mis citas» y un enlace en los correos de cita confirmada, de cambio de hora y de recordatorio. Abre Google Maps; en iPhone, iPad y Mac sale antes una hoja para elegir Apple Maps o Google Maps. Usa las coordenadas del centro y, si no las tiene, la dirección; sin ninguna de las dos no sale. Es solo un enlace: la página no carga nada de Google. Sin migración.
- «Vender producto» (inventario y ficha del cliente) busca el producto por su código de barras: con «Escanear» se abre la cámara dentro del modal y, al leer el código, elige el producto y pasa a la cantidad. También vale un lector USB o escribir el código, y escribir parte del nombre reduce la lista (Intro elige si solo queda uno). Avisa si el código no está en el inventario o el producto está agotado. La cámara no se enciende sola. La cámara es la misma que en «Añadir Producto» (`barcode-camera.js`, común a los dos).
- La API de productos apunta qué centro aporta cada dato: al compartir un producto, Cuquora manda el número del centro (nada más de él) y la API guarda en un registro qué huecos rellenó y cuándo. Así se puede ver quién metió un dato malo y borrar de una vez lo que haya aportado un centro (SQL en `product-api/README.md`). Migración V3 de la API.
- La API de productos guarda las fotos reducidas a 800 px por el lado largo, en JPEG: las de Open Beauty Facts podían pesar varios megas y ahora rondan los 100-200 KB, así que la base de datos y la copia diaria crecen mucho menos. Las que ya son pequeñas se guardan tal cual.
- `docker/corregir-producto.sh` para arreglar a mano un producto de la API de productos sin escribir SQL: ver sus datos y quién lo aportó, cambiar nombre, marca, categoría, formato o descripción, quitar la foto o borrarlo. Cada corrección queda en el registro de aportaciones.
- Crédito a Open Beauty Facts: si la foto de un producto es la que se encontró al escanear y viene de allí, «Ver Info» lo dice debajo («Foto: Open Beauty Facts», licencia CC BY-SA, con enlace a su ficha), y deja de salir si el centro pone su propia foto. Esas fotos tampoco se comparten con la API de productos como si fueran del centro. Párrafo de créditos en los Términos (datos ODbL, fotos CC BY-SA). Migración V32.
- API de productos propia en su propio contenedor (`product-api/`, servicio `product-api` del `docker-compose.yml`): guarda los productos por código de barras en el esquema `productos` de la misma base de datos. Cuando un centro da de alta un producto con código, Cuquora le pasa el nombre, la categoría, la descripción y la foto (nunca el precio ni el stock), y el siguiente centro que lo escanee lo encuentra relleno con el aviso «Otro centro de Cuquora ya lo dio de alta». Si un código no está, la API lo busca en Open Beauty Facts y lo guarda. Lo que aporta un centro solo rellena huecos: no cambia el nombre ni una foto que ya hay. Nueva variable `PRODUCT_API_KEY` en el `.env`.
- Fotos y código de barras en los productos del inventario. Al crear un producto se le puede subir una foto, y desde «Ver Info» se pone, cambia o quita la de los productos propios del centro. En «Añadir Producto» se escanea el código de barras con la cámara del móvil (o con un lector USB, o escribiéndolo): si el producto ya está en el inventario o en el catálogo lo dice o lo elige, y si no, lo busca en Open Beauty Facts y rellena nombre, marca, formato, categoría y foto. Los QR de los envases solo sirven si llevan el código dentro (GS1 Digital Link). El código se guarda con el producto y no se puede repetir en el mismo centro. Migración V31.
- «Descargar mis datos» y «Borrar mi cuenta» en el perfil del cliente (RGPD). La descarga es un JSON con la cuenta, las citas, las fichas y resúmenes que tienen los centros, las reseñas, las compras y los puntos. Al borrar (con la contraseña, o escribiendo BORRAR si entra con Google) se anulan sus citas pendientes con aviso al centro, se borran su ficha, los resúmenes y fotos de sus tratamientos y sus puntos, y la cuenta se queda sin nombre, correo, teléfono ni acceso; las citas pasadas siguen contando en los números del centro y las reseñas se quedan como «Cliente eliminado». Las sesiones abiertas en otros dispositivos se cierran. Migración V30.
- Fotos y vídeos en el resumen del tratamiento: desde la agenda o la ficha del cliente se adjuntan hasta 6 por cita (fotos reducidas, vídeos MP4/MOV/WebM de hasta 30 MB) para enseñar al equipo algo que se entiende mejor viéndolo, como un enrojecimiento poco habitual. Solo los ve el equipo del centro y se ven en grande al pulsarlos.
- «¿Olvidaste tu contraseña?» en el inicio de sesión: llega un enlace al correo para poner una contraseña nueva. Vale una hora y una sola vez; al guardarla se entra directamente en la cuenta y se cierran las sesiones recordadas. Si la cuenta aún no tenía contraseña, llega el enlace para crearla.
- Botón «Rechazar registro» al revisar un centro nuevo: borra el centro sin publicar, las cuentas de su equipo y lo que hayan preparado.
- Botón «Cuquora en Docker» en IntelliJ (`.run/` y `docker-compose.local.yml`): levanta la app, la API de productos y PostgreSQL en http://localhost:8090 con el perfil dev (selector de perfiles y datos de ejemplo), sin chocar con los contenedores de producción.
- Tope de memoria de la app en Docker: 1 GB (`mem_limit` en `docker-compose.yml`). Java usa como mucho el 75 %, unos 768 MB; así no se come la RAM del NAS ni deja sin memoria a los demás programas.
- Fuera los avisos azules «esto lo hace el dueño del centro» que veía un trabajador que no es el dueño en Inventario, Tratamientos y Reseñas. Los botones que no puede usar siguen sin aparecer.
- El healthcheck de la API de productos (`/health`) comprueba la base de datos: si no responde en 2 segundos dice «DOWN» y Docker marca el contenedor como «unhealthy». Antes decía «UP» siempre.
- Reconstruir las imágenes de Docker es mucho más rápido: los dos `Dockerfile` bajan las dependencias de Maven en una capa aparte que se reutiliza mientras no cambie el `pom.xml` (en las pruebas, la app pasó de 81 a 19 segundos y la API de productos de 49 a 10).
- «Mi Centro» pasa a llamarse «Ajustes», y la trabajadora que no es dueña ya no ve el aviso de dueño.
- Documentación: API de productos, código de barras y fotos de productos en el manual, la guía por roles, la evolución del proyecto y el README.
- Teléfono con el prefijo de país en su propia lista y el número agrupado al escribir, en el alta de centros, el registro de clientes y «Mi Centro»; se guarda como «+34 612 345 678». La migración V27 pone así los teléfonos de centros ya guardados.
- Alta de centros: se comprueba la letra o el dígito de control del CIF/NIF/NIE y las direcciones españolas tienen que llevar código postal. Una sola regla para los correos en el navegador y en el servidor.
- En los formularios, el tabulador pasa solo de un campo a otro y al botón de enviar; se salta el ojo de la contraseña, los enlaces entre campos, los «Cancelar», las ✕ de quitar filas y los botones del mapa, que siguen funcionando con ratón o dedo.
- Botón del ojo para ver la contraseña en todos los campos de contraseña (nueva contraseña, invitación, perfil del cliente y «Mi cuenta»).
- Si un cliente contesta a un correo de su cita, la respuesta le llega al dueño del centro (antes iba al buzón de Cuquora).
- Los correos llevan también una versión en texto plano, salen a nombre de «Cuquora» (antes «Cuquora CRM») y el aviso de centro nuevo al admin ya no lleva «[Cuquora Auditoría]» en el asunto, para que caigan menos en spam.
- Documentación: diagrama de los correos que envía la app (Cuquora, Brevo y Cloudflare, y un apartado por cada tipo de correo).
- Documentación al día con la 0.9.0-beta: producción en cuquora.com (NAS y túnel de Cloudflare), correo, formato de los datos del alta y «Rechazar registro»; textos más cortos y términos unificados.
- Documentación más visual para entenderla a la primera: 25 capturas de la app (escritorio y móvil) con marcas numeradas, dibujos de cómo se habla con el centro, la vida de una cita, el alta de un centro, el mapa de la web, la arquitectura, el modelo de datos, el despliegue y la línea de tiempo del proyecto; resumen «En 30 segundos» en cada apartado, preguntas frecuentes y tablas largas plegadas. En el móvil la barra superior sigue enseñando los cuatro documentos.

### Corregido

- Un centro recién dado de alta ya no ve «Algo no ha ido bien» (error 500) al entrar en el panel o en la agenda. Mientras el dueño no guarda su plantilla de ficha técnica, se usa la de por defecto sin guardarla; antes se intentaba guardar dentro de una consulta de solo lectura y PostgreSQL lo rechazaba. También afectaba a la ficha del cliente y a «Descargar mis datos» en centros sin plantilla.
- La trabajadora que no es dueña vuelve a poder quitar avisos de su campana (la «x» y «Limpiar todas»): con los permisos cerrados por defecto del 22 nov se había quedado fuera de la lista del equipo.
- El resumen de la ficha del cliente (visitas, gasto, última visita) cuenta como visita una cita confirmada que ya terminó según la hora del centro, no la del servidor: en un servidor con otra zona horaria podía faltar o sobrar la cita de hace un rato.
- Una clienta ya no puede pedir dos citas que se pisan (pasaba al pulsar dos veces o al pedir la misma hora en otro centro): al reservar y al cambiar la hora se comprueba que no tenga otra cita pendiente, con propuesta o confirmada a esa hora, en ese centro o en otro, y si la tiene se le dice cuál. Se compara en hora real, porque cada centro guarda sus citas en su hora local.
- El logo de la cabecera decía «COQUORA»: ahora dice «CUQUORA» (`big_icon.png`, también en la documentación).
- Centros fuera de la hora de España (Canarias, Portugal, América): las citas se marcaban como completadas antes de tiempo (en Canarias una cita de 30 minutos, antes de empezar; en México, horas antes) y los recordatorios de 24 h se contaban con la hora de España. Ahora se usa la hora local de cada centro para completar citas, enviar recordatorios, decidir si una cita ya ha pasado, en «Mis reservas» y en los contadores de hoy y mañana del panel y de la campana.
- Copia de seguridad (`docker/backup-db.sh`): si `pg_dump` fallaba se guardaba un archivo vacío como si fuera una copia buena y se seguían borrando las de más de 30 días. Ahora comprueba que la copia está completa, sale con error si no lo está y no borra nada; siempre conserva las 7 más recientes y puede dejar una segunda copia en otra carpeta (`BACKUP_COPY_DIR`).
- Solicitudes que nadie contestó a tiempo: cuando pasaba su hora seguían contando como pendientes en el contador del panel, en la campana (que llevaba a un día ya pasado) y en la agenda, aunque «Por aprobar» no las enseñaba; y aún se podían aceptar o proponerles otra hora. Ahora no cuentan, no se pueden aceptar ni proponer, y en la agenda, en la ficha del cliente y en el historial de «Mis reservas» salen como «Sin respuesta».
- Al aceptar una de las horas que propone el centro se comprueba, como al reservar, que la clienta no tenga otra cita a esa hora (en ese centro o en otro).
- Inventario: el botón «+1» se apaga al llegar a 999 unidades en vez de dar error.
- Anular una venta devuelve las unidades bloqueando el producto, como vender y ajustar: un ajuste a la vez ya no se pierde.

### Seguridad

- Cambiar la contraseña (perfil del cliente o «Mi cuenta» del trabajador) o restablecerla con «¿Olvidaste tu contraseña?» cierra las demás sesiones abiertas de esa cuenta: quien la tuviera abierta en otro navegador sale en su siguiente pantalla con el aviso «Tu contraseña ha cambiado. Vuelve a iniciar sesión.». La sesión desde la que se cambia sigue abierta. Antes solo se olvidaban los dispositivos con «Recordar mi sesión».
- La app entra en PostgreSQL con su propio usuario (`cuquora_app`), dueño solo de las tablas de Cuquora: puede crear y cambiar sus tablas (las migraciones de Flyway), pero no crear usuarios ni bases de datos ni leer el esquema `productos`. Antes usaba `POSTGRES_USER`, que es superusuario y ahora solo usan `db-setup` y la copia de seguridad. Lo crea `db-setup`, que tras restaurar una copia vuelve a poner bien los dueños. Nueva variable `APP_DB_PASSWORD` en el `.env` (sin ella, `docker compose up` se para con un aviso).
- Sin scripts en línea: los 11 que había dentro de las plantillas (login, registro, contacto, buscador de centros, agenda, ficha del cliente, plantilla de la ficha, tratamientos, inventario, horario del profesional y «Mis citas») pasan a ficheros de `js/pages/`, y la política de seguridad del navegador (CSP) ya solo deja ejecutar los `.js` de la propia web (`script-src 'self'`, sin `'unsafe-inline'`). Un HTML que alguien consiguiera colar no podría ejecutar nada. Los datos de la agenda van en un bloque JSON que no se ejecuta. Un test nuevo falla si vuelve a aparecer un script en línea.
- S-12: nadie entra en un equipo sin aceptarlo. Si el dueño añade el correo de un trabajador que ya tiene cuenta y está sin centro, le llega «Centro te invita a su equipo» y solo entra al pulsar «Unirme a Centro» en el enlace (o al crear su contraseña, si aún no tenía). Antes entraba directamente. La invitación dura 7 días y se puede pedir otra en la misma página.
- El enlace «Publicar centro» del correo a administración caduca a los 30 días. Después, la página dice «Enlace caducado» y deja pedir otro, que llega siempre al correo de administración; el viejo deja de valer.
- Ajuste rápido de stock (+/−): cada ajuste suma o resta como mucho 10 unidades, ningún producto pasa de 999 (también al darlo de alta) y la fila se bloquea mientras tanto, así dos ajustes a la vez se aplican los dos. Antes un número enorme podía desbordar el contador.
- `cloudflared` con versión fija (`2026.10.7`) en vez de `latest`: una reconstrucción ya no trae una versión nueva sin probar.
- Fuera `SPRING_FLYWAY_BASELINE_ON_MIGRATE=true` del `docker-compose.yml`: solo hacía falta para bases de datos de antes de Flyway. Si un día faltase el historial de Flyway, la app no arranca en vez de dar por hechas migraciones que no se han aplicado.
- La API de productos entra en PostgreSQL con su propio usuario (`productos_api`), dueño solo del esquema `productos` y sin ningún permiso sobre las tablas de Cuquora. Antes usaba `POSTGRES_USER`, que es superusuario. Lo prepara el servicio nuevo `db-setup` del `docker-compose.yml` en cada arranque. Nueva variable `PRODUCT_API_DB_PASSWORD` en el `.env`.
- Librerías al día con sus parches de seguridad: Spring Boot pasa de 4.1.0 a 4.1.2 en la app y en la API de productos, lo que trae Tomcat 11.0.27 (corrige, entre otros, saltos de las restricciones de seguridad CVE-2026-65182 y CVE-2026-76183, respuestas cruzadas entre peticiones CVE-2026-86350 y CVE-2026-101356 y varios cuelgues por HTTP/2 y WebSocket), Spring Framework 7.0.10 (CVE-2026-59281, XSS en mensajes de error), Spring Security 7.1.2 y el driver de PostgreSQL 42.7.14 (CVE-2026-54291). La librería de códigos de barras zxing pasa de 3.5.3 a 3.5.4.

## [0.9.0-beta] - 2026-11-03

Primera versión numerada. Recoge todo lo hecho desde el 17 de julio de 2026
(las «beta 1» y «beta 2» de julio eran demos sin número).

### Añadido

**Para los clientes**

- Buscador de centros con mapa, filtros («Abierto ahora», «Con ofertas», «4 o más estrellas»),
  primer hueco libre de los próximos 14 días y si el centro está abierto ahora.
- Ficha pública de cada centro en `/c/<nombre>`, sin iniciar sesión: carta con precios y ofertas,
  horario, opiniones y botón «Compartir». Reservar pide entrar y vuelve con el tratamiento elegido.
- Reserva de citas paso a paso con calendario propio, paso «¿Con quién?» (cualquiera o un profesional)
  y huecos según el horario del centro y de cada profesional.
- «Mis reservas»: próximas e historial, volver a reservar, cambiar la hora hasta el plazo que pone el centro
  y sincronización con Google Calendar.
- Reseñas verificadas (solo de citas completadas), aviso «¿Qué tal tu cita?» y opiniones con filtros.
- Tarjeta de puntos de cada centro en «Mis citas».
- Campana de avisos y correos de citas (Brevo); los avisos se pueden quitar uno a uno o todos.
- Registro, inicio de sesión con Google y sesión recordada.

**Para los centros**

- Alta de centros paso a paso con vista previa, foto, horario, pin en el mapa e invitaciones al equipo;
  administración revisa y publica.
- Agenda flexible (día, semana y pantalla completa): cabinas, citas creadas o movidas por el trabajador,
  propuestas de hora, cancelaciones, bloqueos y «no vino». Sincronización con Google Calendar.
- Aceptación automática de reservas (opcional).
- Clientes con fichas personalizables por centro, resumen de cada tratamiento con avisos
  (alergias, reacciones) y venta de productos con control de stock.
- Inventario y carta de tratamientos con vista de tarjetas o lista, filtros y ofertas con fecha de fin.
- «Mi Centro»: datos, horario, foto, dueño del centro, equipo (invitar, reenviar, quitar),
  horario de cada profesional, foto de perfil, tarjeta de puntos y enlace corto para reservar.
- Cartel A4 con código QR para el mostrador y descarga del QR en PNG y SVG.
- Análisis del centro: 8 cifras (ingresos, visitas, ocupación, clientes atendidos…), vista por meses
  y por año, rendimiento por profesional y exportación a CSV.
- Respuesta del dueño a las reseñas.

**Web y despliegue**

- Página de inicio con funcionalidades, contacto, aviso legal, privacidad, cookies y 404 propia.
- Modo oscuro completo y diseño adaptado a móvil, media pantalla y escritorio ancho.
- Google: ficha con datos estructurados (schema.org), `sitemap.xml` y `robots.txt`.
- Docker con PostgreSQL 16, migraciones Flyway (V1 a V26) y copia diaria de la base de datos.
- Perfil `prod` que no arranca si falta algo importante (SITE_URL https, claves, cookies seguras…).
- Túnel de Cloudflare (`cloudflared`) para publicar en cuquora.com sin abrir puertos.

### Cambiado

- Las direcciones del cliente usan el nombre del centro, nunca su id.
- Cabecera común en las pantallas del panel (icono, miga de pan y título).
- Iconos Lucide servidos desde la propia web.
- Al estirar la página en iPhone/iPad, arriba y abajo se ve el color de la cabecera y del pie
  en vez de blanco; el menú móvil también llega hasta el borde.
- Alta de centros en móvil: flechas de los pasos más altas, con sitio para su icono.

### Corregido

- Recordatorios de citas que fallaban con «Check constraint invalid».
- Test de análisis que fallaba antes de las 11:00.
- Muchos arreglos visuales en móvil y anchos intermedios.

### Seguridad

- Spring Security con roles de cliente y trabajador, CSRF y aislamiento entre centros
  (un centro nunca ve datos de otro).
- Acciones solo para el dueño del centro.
- Login bloqueado 15 minutos tras varios fallos, contraseñas de 8 caracteres o más y fuera las más usadas.
- Arreglos de la auditoría del 30 de octubre de 2026 (S-01 a S-16): límites por IP en formularios,
  tope de correos por centro, CSP y cabeceras de seguridad, cookies `HttpOnly`/`SameSite`/`Secure`.
- Secretos solo en `.env`, nunca en el código.

[Sin publicar]: https://github.com/Alexxlpz/CRM_CBelleza/compare/v0.10.0-beta...HEAD
[0.10.0-beta]: https://github.com/Alexxlpz/CRM_CBelleza/compare/v0.9.0-beta...v0.10.0-beta
[0.9.0-beta]: https://github.com/Alexxlpz/CRM_CBelleza/releases/tag/v0.9.0-beta
