# FullStatus Student

**Propiedad intelectual exclusiva de PRISMAL MESH.** Todos los derechos reservados. Marca: `PRISMAL MESH` (dos palabras, mayúsculas, separadas por un espacio).

App Android de exámenes de opción múltiple para alumnos, con reglas anti-trampa, y consulta de asistencias.
Es la versión 2.0 de lo que antes se llamaba **CheckMyKnowledge**. **FullStatus** es el programa de escritorio que usa el administrador (registro de asistencia, repo `FullStatus`); **FullStatus Student** es la app del alumno. El profesor administra materias, secciones y preguntas, y ve resultados desde un panel web (`admin.html`, repo `CMKAdmin`).
> **Nombres que NO cambiaron a propósito** (cambiarlos haría que Android trate la app como otra distinta y obligaría a mover carpetas): `applicationId` / `namespace` = `com.prismalmesh.checkmyknowledge`, la carpeta `src/main/java/com/prismalmesh/checkmyknowledge/` y el artifact `checkmyknowledge-apk` del workflow. Si algún día se renombran, hay que cambiarlos todos juntos (y `origenBase()` en `MainActivity.java` usa el package como origen de los videos de YouTube).

## Cómo está armado

| Archivo                                   | Qué es                                                                                                                                                                         |
| ----------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `src/main/java/.../MainActivity.java`     | Cascarón nativo: abre un WebView con la app y hace cumplir las reglas anti-trampa.                                                                                             |
| `src/main/assets/index.html`              | La app del alumno (HTML + JS puro, sin librerías). Habla con Supabase.                                                                                                         |
| `admin.html`                              | Panel del profesor (login, preguntas, secciones, materias, importar examen por script, resultados). Se abre en un navegador; no va dentro del APK. Vive en el repo `CMKAdmin`. |
| `src/main/AndroidManifest.xml`            | Nombre visible de la app (`android:label` = "FullStatus Student"), permisos y bloqueo de orientación / multiventana.                                                           |
| `build.gradle.kts`, `settings.gradle.kts` | Compilación Gradle (`rootProject.name` = `fullstatus-student`).                                                                                                                |
| `.github/workflows/build.yml`             | Compila el APK en GitHub Actions.                                                                                                                                              |

Backend: Supabase (tablas `materias`, `preguntas`, `resultados`, `alumnos`, `asistencias`; funciones RPC `validar_matricula`, `calificar_examen` y `consultar_asistencias`).

## Acceso del alumno (`index.html` + Supabase)

- **Solo con matrícula.** El alumno escribe su matrícula; la app llama a la función `validar_matricula` de Supabase. Si existe y está activa, entra; si no, ve "Matrícula no registrada" (sin pistas de matrículas parecidas).
- **Pantalla de inicio:** después de entrar se muestran nombre, matrícula y grupo, y un menú con **Exámenes** y **Asistencias**. La vigilancia anti-trampa empieza solo al pulsar "Comenzar examen"; moverse por el inicio y por Asistencias no anula nada.
- **Encabezado del examen:** barra fija arriba con el reloj y, debajo, `nombre · matrícula · Grupo`, tal como los devuelve el servidor.
- **La validación es del lado del servidor.** Tabla `alumnos(matricula PK, nombre, grupo, activo, creado_en)` con RLS: el rol `anon` no puede leerla ni escribirla (privilegios revocados), solo el admin desde el panel. La lista completa nunca viaja a la app.
- **Funciones RPC:**
  * `validar_matricula(p_matricula)` → `{matricula, nombre, grupo}` o error `Matrícula no registrada`.
  * `calificar_examen(p_materia_id, p_matricula, p_respuestas)` → valida la matrícula OTRA VEZ, toma nombre y grupo de la tabla y guarda el resultado. **Ya no acepta un nombre libre** (la versión anterior `calificar_examen(bigint, text-nombre, jsonb)` se eliminó para que no sirva de puerta trasera: un APK anterior ya no puede calificar).
  * `consultar_asistencias(p_matricula)` → valida la matrícula en el servidor y devuelve SOLO las asistencias de esa matrícula (ver "Asistencias del alumno").
- **Resultados:** `resultados` tiene columnas nuevas `matricula` y `grupo`; `nombre` guarda solo el nombre.
- **Alumnos:** por ahora se administran desde el Table Editor de Supabase (se puede importar un CSV con columnas `matricula,nombre,grupo`). `activo = false` impide entrar sin borrar historial.
- **Límite conocido:** al ser acceso solo por matrícula, quien conozca la matrícula de un compañero puede entrar como él (y ver sus asistencias), y puede probar matrículas (suelen ser predecibles). No hay otro factor. Si hace falta, añadir un solo intento por matrícula/materia o un PIN por alumno.

- **Sesión del alumno (token):** `validar_acceso` devuelve además un `token` (vale 12 h; en el servidor solo se guarda su hash en `sesiones_alumno`). `index.html` lo guarda **solo en memoria** (`alumno.token`) y lo manda como `p_token` en `mis_materias`, `consultar_asistencias`, `mis_calificaciones` y `mis_examenes` (función `rpcAlumno`). Con `config.exigir_sesion = 'true'` en Supabase, una matrícula sola ya no devuelve datos; con `'false'` (valor inicial) el token se manda pero no se exige. Si el servidor responde «Sesión no válida», la app regresa al acceso con el aviso «Tu sesión venció».

## Asistencias del alumno

Las asistencias se **capturan en FullStatus de escritorio** (repo `FullStatus`) y la app Student solo las **consulta**.

- **Origen de los datos:** el módulo `supabase-asistencias.js` de FullStatus sube el estado local a Supabase con la función `publicar_asistencias` (solo la puede ejecutar un usuario registrado en la tabla `admins`). Cada subida **reemplaza** lo que hubiera de ese grupo.
- **Cruce de alumnos:** FullStatus no guarda matrícula, así que `publicar_asistencias` liga a cada alumno con la tabla `alumnos` **por nombre** (se ignoran acentos, mayúsculas y orden de las palabras; si hay homónimos desempata por grupo). Los que no se pueden ligar no verán sus asistencias y FullStatus los lista con un aviso.
- **Tabla `asistencias`:** `(matricula, origen_grupo, grupo, materia, fecha, estado, justificada, nota)`; `estado` es `P` (asistencia), `A` (falta) o `R` (retardo). **RLS cerrada:** ni `anon` ni `authenticated` pueden leerla ni escribirla directo; solo las funciones `SECURITY DEFINER` la tocan.
- **`consultar_asistencias(p_matricula)`** devuelve un arreglo, uno por materia/grupo: `grupo, materia, asistencias, justificadas, faltas, retardos, faltas_equivalentes, detalle[]`. Las cuentas se calculan en el servidor; la app solo las muestra.
- **Reglas de cuenta (las mismas de FullStatus):** una falta justificada cuenta como asistencia; cada 3 retardos equivalen a 1 falta (`faltas_equivalentes = faltas + retardos / 3`, entero).
- **Pantalla (`pantallaAsistencias` en `index.html`):** una tarjeta por materia con los totales, y un botón "Ver detalle" que abre la lista por fecha con su etiqueta (Asistencia, Falta, Retardo, Falta justificada) y la nota del justificante. Sin `alert`/`confirm`, y no inicia la vigilancia anti-trampa.
- **Permisos:** `anon` debe poder ejecutar `consultar_asistencias` (`grant execute ... to anon`). Si la pantalla no carga o el login falla con `permission denied`, revisar con `has_function_privilege('anon', oid, 'execute')`.

## Diseño de la app (rediseño del 24/dic/2026)

Pensada para universitarios en un celular y con prisa: **poco texto, números grandes, íconos y una acción clara por pantalla**. Todo vive en `index.html` (estilos en el `<style>`, pantallas en el `<script>`).

- **Colores** (variables en `:root`): tinta violeta oscura `#1C1A33` (texto y botones), amarillo lápiz `#FFC83D` (lo que hay que hacer: examen para presentar, Comenzar, Terminar), fondo `#F2F4F8`, y los de asistencia: verde asistencia, rojo falta, naranja retardo, violeta justificada.
- **Letra Lexend** (diseñada para leer con menos esfuerzo; SIL Open Font License 1.1) **incrustada en base64** dentro del `@font-face`: la página se carga con `loadDataWithBaseURL` y no puede leer archivos de la app, así que una fuente en otro archivo no cargaría. Funciona sin internet.
- **Íconos Lucide** (licencia ISC) como SVG dentro de `ICONOS` y la función `icono(nombre)`. Para agregar uno, copiar el contenido del `<svg>` de lucide.dev.
- **Pantallas:** acceso → inicio (credencial + materias a la vista, cada una con sus últimas clases en puntos de color y etiqueta amarilla si tiene examen) → materia (una pestaña por unidad que abre la de hoy: calificación grande con barra y marca del mínimo, desglose, asistencias en puntos y conteos, «Ver fechas»; botón fijo «Exámenes», amarillo si hay uno para presentar) → exámenes (el disponible resaltado; toda su tarjeta es el botón) → antes de empezar (3 reglas cortas con ícono) → examen → resultado.
- **Botón Atrás de Android:** `MainActivity.onBackPressed()` llama a `window.atras()`. Cada pantalla le dice a dónde regresar con `pantalla(nodo, alRegresar)`; si no hay a dónde (acceso, inicio, resultado), devuelve `false` y Android cierra la app como antes. Mientras cargan las preguntas o se califica, Atrás no hace nada (`sinAtras`). Durante el examen Android ni siquiera la llama.
- **Textos:** cortos y en segunda persona. Nada de mayúsculas sostenidas: los nombres de materias y alumnos se muestran con `bonito()` («Controladores Lógicos de Programación», «Inglés VI»); el dato original no cambia.
- **Barras del sistema:** la barra de estado y la de navegación son del color del fondo con íconos oscuros (`MainActivity.onCreate`).
- Para revisar cómo se ve: un simulador con Playwright que reemplaza `fetch` y `window.Android` con datos de prueba y toma capturas a 390 px (así se hizo el rediseño).

## Horario de mis materias (desde el 29/dic/2026)

El profesor carga su horario en FullStatus Admin (Grupos → «Mi horario») y la app lo pide con la RPC `mi_horario(p_matricula, p_materia | null, p_token)`: solo las clases de las materias del alumno **con su grupo** (su grupo de registro y los de sus asistencias o calificaciones; el grupo de prueba ve todas). Devuelve `[{ materia, grupo, dia (1 = lunes … 7 = domingo), inicio, fin, aula }]`. Solo manda clases (`tipo = 'clase'`): las actividades complementarias que el profesor agregue a su semana (Estadías, Proyectos, Asesorías, Tutorías) nunca llegan a la app del alumno (desde el 30/dic/2026, migración `horario_actividades_complementarias`).

- **Inicio:** en cada materia, la próxima clase: «Ahora, hasta las 9:00», «Hoy 7:00», «Mañana 7:00» o «Viernes 11:00» (amarilla si es hoy). Una sola llamada para todas las materias.
- **Materia:** arriba de las unidades, la tarjeta «Horario»: un renglón por clase (día, hora y aula), el día de hoy marcado, las horas a la semana y «Próxima clase». Se ve aunque todavía no haya asistencias ni calificaciones.
- **Clases publicadas:** si la clase tiene fecha (Clases del Admin con el horario), la lista dice «Clase 2 · mié 6 ene» y la pantalla de la clase muestra la fecha (`mis_clases` manda `fecha` y `sesion`).
- Si el servidor no tiene la función o el profesor no ha cargado horario, la app se ve igual que antes.

## Clases que publica el profesor (desde el 29/dic/2026)

En cada materia, dentro de la pestaña de la unidad, aparece la tarjeta **«Clases»** (entre la calificación y la asistencia) con las clases que el profesor publicó desde FullStatus Admin (**Clases → «Para alumnos»**). Cada renglón dice si es teoría o práctica, cuánto dura y si tiene entrega. Al tocarla se abre la clase:

- **Mensaje de tu profe** (si dejó uno), **Lo que vas a lograr** (con de qué trata), **Actividad** con **Entregas**, las **hojas de trabajo** (las largas se recortan con «Ver toda la hoja»), **Cómo te van a evaluar** (criterios con sus puntos y el total) y **Para repasar**.
- Solo llega lo que el profesor marcó al publicar: nunca su guion, la explicación, las soluciones, las respuestas ni sus consejos. Las respuestas de las hojas se quitan en el Admin antes de publicar.
- Lectura: RPC **`mis_clases(p_matricula, p_materia, p_token)`** (misma sesión que `mis_calificaciones`). El servidor solo manda las clases publicadas para la materia y el grupo del alumno (por su asistencia o calificaciones en esa materia; el grupo de prueba ve todas). Si el servidor aún no tiene la RPC, la materia funciona igual sin la tarjeta.
- La clase va a la unidad por el número de su nombre («Unidad 2»); si la unidad no trae número, por su lugar. Atrás regresa a la misma unidad.
- Al cerrar el cuatrimestre en el Admin, las clases publicadas dejan de verse.
- **Material visual (31/dic/2026):** si el profesor le agregó a la clase el material que le dio Gemini (Admin: Clases → «Material visual»), sale después de «Lo que vas a lograr», un panel por bloque: **comparador** con dos pestañas y tabla rápida, **glosario** con filtro por categoría, **diagrama** que se toca por partes (cada parte se marca y se explica) y **bornes del equipo** con puntos numerados sobre la foto real (detalle y «Precaución»; sin foto, la lista de puntos). En la lista de clases el renglón dice «material visual». Llega dentro de `contenido.visual` de `mis_clases`.
- El material lo dibuja el bloque **`VISUAL-CLASE`** de `index.html`: es una copia exacta de `visual-clase.js` de FullStatus (Admin). No se edita aquí: se cambia allá y se vuelve a copiar entre las marcas. Por seguridad vuelve a revisar y limpiar todo antes de mostrarlo: el SVG se reconstruye con una lista cerrada de etiquetas y atributos (sin scripts, eventos, estilos, imágenes ni enlaces de fuera), todo el texto va con `textContent` y las fotos solo se aceptan con `https://`. Si el material viene dañado, la clase se ve sin él.

## Cómo ve el examen el alumno (`index.html`)

- **Una sección por pantalla, con todas sus preguntas juntas.** Las preguntas se agrupan por el texto de `preguntas.seccion`: cada vez que cambia respecto a la pregunta anterior (en orden) empieza una sección nueva (en pantalla, «Parte N de M»). Las preguntas seguidas sin sección forman un solo grupo sin título. Botones fijos abajo: **‹** (parte anterior) y **Siguiente**; el alumno puede volver a corregir respuestas. Arriba, junto al reloj, una **barra amarilla** muestra cuántas preguntas lleva contestadas.
- **El contexto (video/texto) se muestra una sola vez** cuando varias preguntas seguidas de la misma sección lo comparten; reaparece si cambia.
- **Temporizador de 1 hora** (`DURACION_MIN = 60` al inicio del `<script>`). Barra fija arriba con la cuenta regresiva; se pone roja en los últimos 5 min. Se calcula con una hora de fin (`Date.now()`), no restando 1 por tick. Al llegar a 0 el examen **se entrega solo** con lo contestado.
- **Preguntas sin responder** se envían como `-1` en `p_respuestas` (nunca `null`), así el arreglo siempre lleva un número por pregunta y `-1` cuenta como mala (verificado: `calificar_examen` solo compara `respuesta = correcta`).
- En la última sección, si faltan respuestas se avisa una vez («Te faltan N», con un botón por pregunta que falta que lleva directo a ella) y el segundo toque en **Terminar así** entrega. No se usa `confirm()`: en el WebView no funciona y robaría el foco (anularía el examen).
- El reloj corre solo en el cliente: si el alumno cierra la app, el examen se anula y empieza de cero con reloj nuevo (misma regla de siempre).

## Reglas anti-trampa (en `MainActivity.java`)

Mientras el examen está activo, la app se **cierra por completo** y el alumno empieza de cero si:

- pierde el foco (notificaciones, ventanas flotantes),
- va a Inicio, Recientes o cambia de app,
- el sensor de proximidad queda tapado 800 ms seguidos (celular pegado a la pantalla).

Además: capturas y grabación de pantalla bloqueadas (`FLAG_SECURE`), botón Atrás desactivado,
sin orientación horizontal ni multiventana, sin navegación a otros sitios.

### Sensor de proximidad: detalles y límites

- Se considera "cerca" una lectura menor a `min(rangoMáximoDelSensor, 5 cm)` (`DISTANCIA_CERCA_CM`).
- Solo detecta algo pegado al **borde superior** de la pantalla (donde está el sensor). Un segundo celular al lado o más abajo **no** se detecta: es una defensa parcial.
- Si el equipo no tiene sensor, la defensa no se activa en ese equipo.
- **Estado (2/oct/2026): en pruebas reales sigue sin anular el examen; investigación en pausa.** Para diagnosticar existe `DEPURAR_SENSOR`.

### Modo depuración del sensor (`DEPURAR_SENSOR`)

Con `DEPURAR_SENSOR = true` en `MainActivity.java` la app muestra avisos (Toast) con el sensor detectado, su rango y cada lectura (`valor`, `umbral`, `cerca`, `examenActivo`). Los Toast no roban el foco, así que no anulan el examen.

| Qué ves al tapar el sensor con el examen empezado | Causa                                                        |
| ------------------------------------------------- | ------------------------------------------------------------ |
| Ninguna lectura                                   | El sensor no entrega eventos o no se tapa el sensor correcto |
| `cerca=true examenActivo=false`                   | Falla el puente JS (`iniciarExamen` no llega)                |
| `cerca=true examenActivo=true` y no se cierra     | Bug en el temporizador                                       |

**⚠ Antes de repartir el APK a los alumnos, poner `DEPURAR_SENSOR = false`.**

## Panel del profesor (`admin.html`)

Pestañas: **Preguntas · Secciones · Materias · Importar · Resultados**.

### Preguntas

- Filtros por materia y por sección (incluye "(Sin sección)").
- Casilla por pregunta y "seleccionar todas las visibles". Con las marcadas: **Asignar sección**, **Quitar sección** (no borra preguntas) y **Borrar seleccionadas**.
- **Borrar todas las visibles**: borra lo que muestre el filtro actual (sin filtros = todo). Pide escribir `BORRAR`.
- Cada pregunta muestra etiquetas de sección y de contexto (▶ Video / 📄 Texto de apoyo).

### Secciones

Las secciones **no son una tabla**: son un texto libre en `preguntas.seccion` (así lo usa `index.html`). Por eso:

- *Agregar* = poner ese texto a un grupo de preguntas, por rango de `#` de orden ("de la 11 a la 20 es Listening") o con las casillas de Preguntas.
- *Renombrar* cambia el texto en todas sus preguntas. *Quitar sección* vacía el texto (las preguntas se conservan). *Borrar preguntas* elimina la sección con sus preguntas.
- ⚠ Como el alumno ve **una sección por pantalla**, las preguntas de una sección deben tener `orden` consecutivo; si se intercalan con otra sección, se partirán en varias pantallas.

### Materias

Crear, editar (nombre/orden), **Activar/Desactivar** (oculta a los alumnos sin borrar nada) y **Borrar**. Borrar una materia elimina sus preguntas y, con confirmación aparte, sus resultados. Si solo quieres ocultarla, desactívala.

### Importar por script (Apps Script de Forms)

Además de `FormApp.create`, `addMultipleChoiceItem`, `setTitle`, `createChoice`, `setChoices`:

| Llamada                                                              | Efecto                                                                                                                                  |
| -------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------- |
| `FormApp.create('Título')`                                           | El título es la **sección** de sus preguntas                                                                                            |
| `exam.addSectionHeaderItem().setTitle('Listening')`                  | Cambia la **sección** de las preguntas siguientes y reinicia el contexto                                                                |
| `...setHelpText('texto')` (en el encabezado)                         | Ese texto es el **contexto** de las preguntas siguientes (p. ej. pasaje de lectura)                                                     |
| `exam.addVideoItem().setVideoUrl('link YouTube')`                    | Las preguntas siguientes llevan ese **video** (se guarda en cada una; el alumno lo ve una vez por bloque) hasta otro video o encabezado |
| `item.setContext('link o texto')` / `item.setVideoUrl(...)`          | Contexto solo para esa pregunta                                                                                                         |
| `exam.addPageBreakItem().setTitle('SECTION 1')`                      | Inicia una **sección** (título de la página); un encabezado posterior se agrega: `SECTION 1 · Part A`                                   |
| Link de YouTube dentro de un `setHelpText('... Click to play: URL')` | Se detecta y se guarda solo el video (la app muestra solo el video si hay link)                                                         |

Las funciones auxiliares con parámetros (p. ej. `addQuestion(exam, ...)`) no se ejecutan solas: solo las funciones sin parámetros; `Logger.log` y `exam.getEditUrl()` se aceptan y se ignoran. Los links de YouTube (watch, youtu.be, embed, shorts, live) se guardan siempre como `https://www.youtube.com/watch?v=ID`, que es el formato que reconoce `index.html`. Un link que **no** sea de YouTube se marca como error (los links externos rompen el examen).

### Videos de YouTube dentro de la app

Una página `file://` no tiene origen válido y YouTube responde "error de configuración del reproductor". Por eso `MainActivity` carga `index.html` con `loadDataWithBaseURL(origenBase(), ...)` (origen `https://<package de la app>`) y activa DOM storage. Si el error persiste, cambiar solo `origenBase()`. Un video con embebido deshabilitado por su dueño tampoco carga: probar con otro.

### Permisos (RLS)

El panel cuenta las filas afectadas por cada operación; si la base no deja modificar, avisa en lugar de fingir éxito. Para crear/editar/borrar **materias** hace falta una política RLS que permita al admin escribir en `materias` (igual que la que ya existe para `preguntas`).

## Reglas para quien modifique el código (persona o IA)

1. **Comenta el código.** Los comentarios son obligatorios: explican el *porqué*, no solo el qué, para que cualquiera pueda retomarlo.
2. **Entrega archivos completos y listos para descargar**, no fragmentos.
3. **Actualiza este README** en cada cambio relevante.
4. **Nunca se envía la respuesta correcta al cliente.** `index.html` solo pide `texto, opciones, contexto, seccion`; la calificación la hace `calificar_examen` en Supabase. No agregar `correcta` al `select` del cliente.
5. **Cualquier regla anti-trampa nueva debe terminar en `anularExamen()`** de `MainActivity.java`.
6. **Los links externos romperían el examen**: abrir otra app (p. ej. YouTube) hace que la app pierda el foco y se anule. Los videos van *embebidos* (iframe), nunca como link.
7. **El puente JS↔Java** (`Puente`, `window.Android`) tiene tres métodos: `iniciarExamen`, `terminarExamen`, `salir`. Si cambias nombres, cámbialos en `index.html` también.
8. **No volver a agregar pasos al workflow que hagan commit/push** al repo (ver nota en `build.yml`).
9. La clave `anon` de Supabase en `index.html` y `admin.html` es pública por diseño; la seguridad real está en las políticas RLS. **Nunca poner la Secret key (service_role) en el cliente ni en el repo.**
10. **`DEPURAR_SENSOR` debe estar en `false`** en cualquier APK que se reparta a alumnos.
11. **No usar `alert()`/`confirm()`/`prompt()` en `index.html`**: abren un diálogo nativo que roba el foco y anula el examen. Usar mensajes dentro de la página.
12. **La lista de alumnos y las asistencias nunca van completas en el cliente.** Viven en las tablas `alumnos` y `asistencias` (RLS cerrada para `anon`); la app solo usa `validar_matricula`, `calificar_examen` y `consultar_asistencias`. No dar permisos de lectura a `anon` sobre `alumnos` ni sobre `asistencias`. Si una función RPC deja de funcionar con `permission denied`, el rol `anon` perdió su `execute`: comprobarlo con `has_function_privilege`.
13. **Identidad de marca:** todo comentario, documento o variable que nombre a la empresa usa `PRISMAL MESH` (dos palabras separadas por un espacio). Los archivos nuevos llevan en el encabezado: `Propiedad intelectual de PRISMAL MESH. Todos los derechos reservados.`

## Compilar

Push a `main` (o "Run workflow" en la pestaña Actions). El APK queda como artifact `FullStatus-Student-apk`. `admin.html` no se compila: se sube/abre aparte.

**Secreto requerido:** el workflow exige el secreto de GitHub `CMK_FIRMA_SECRETO` (Settings → Secrets and variables → Actions → New repository secret). Los secretos son **por repositorio**: no viajan al copiar o clonar el código. Es la clave con la que la app firma sus llamadas al servidor (64 caracteres aleatorios, en una sola línea) y debe ser **idéntica** a la fila `firma_secreto` de la tabla `config` de Supabase: si cambia en un lado y no en el otro, la app ya no puede calificar. No tiene que ver con la firma del APK (esa es la llave de la sección siguiente). **Guárdalo en un lugar seguro**: GitHub no lo vuelve a mostrar. Sin este secreto el paso "Verificar secreto de firma" detiene el build.

### Firma estable del APK

Para que cada APK nuevo se instale **encima** del anterior (sin desinstalar), todos deben firmarse con la misma llave. El workflow la toma de 4 secretos del repo (Settings → Secrets and variables → Actions):

| Secreto | Qué es |
|---|---|
| `CMK_KEYSTORE_B64` | El archivo de la llave (`.jks`, PKCS12) en base64, en una sola línea (o su primera mitad, ver abajo) |
| `CMK_KEYSTORE_B64_2` | Opcional: la segunda mitad del base64. Al pegar los ~5,800 caracteres en la página de GitHub el texto se cortó en 5,120, así que la llave va en dos mitades y el workflow las une en orden |
| `CMK_KEYSTORE_PASS` | Contraseña de la llave |
| `CMK_KEY_ALIAS` | Alias dentro del archivo (`fullstatus-student`) |
| `CMK_KEY_PASS` | Contraseña de la clave (en PKCS12 es la misma que `CMK_KEYSTORE_PASS`) |

La llave se generó el 10/dic/2026 en la PC del profesor (nunca en el repo) con `keytool`, en la carpeta `FullStatus-Student-llave` junto con `LEEME-llave.txt` (contraseña y alias), y se respalda fuera de la computadora: **si se pierde, ningún APK futuro se podrá instalar encima** y habrá que desinstalar la app en todos los teléfonos.

**Huella SHA-256 del certificado** (la que se registra, por ejemplo, en la verificación de desarrollador de Google): `EC:08:47:A9:A9:CE:51:06:52:E0:01:A4:7E:BE:6E:AC:E7:9B:AB:0C:F7:30:20:F8:B8:EB:EE:E1:BF:40:34:62`. Todo APK repartido debe mostrar esta huella en el paso «Verificar la firma del APK».

**La llave es obligatoria.** El paso «Preparar llave de firma estable» detiene el build si falta cualquiera de los 4 secretos, si el base64 no es válido o si la contraseña y el alias no abren la llave. El paso «Verificar la firma del APK» imprime la huella SHA-256 del certificado y detiene el build si el APK no salió firmado con ella. Así ya no puede llegar a los artifacts un APK con llave de un solo uso. El primer APK con la llave estable **sí pide desinstalar** la versión anterior (las anteriores se firmaban con llaves de un solo uso); de ahí en adelante, ya no.

## Historial de cambios

### 2026-12-31 23:55 (México) — Material visual dentro de la clase

- **`index.html`:** bloque `VISUAL-CLASE` (estilos `.vis-*` y el script `FullStatusVisual`, copia de `visual-clase.js` de FullStatus); `pantallaClase()` dibuja `contenido.visual` después de «Lo que vas a lograr» y `tarjetaClases()` agrega «material visual» al renglón.
- **Pruebas:** `alumno_test.js`: lista, los 4 paneles, pestañas, filtro, tocar el diagrama, foto con puntos, lista sin foto, material con código metido (no corre nada ni queda HTML) y material inválido (la clase se ve normal). `clases_sim.js` y `horario_sim.js`: todo bien.

### 2026-12-30 01:30 (México) — Horario de mis materias
- **Pedido del profesor:** que se vean los horarios de cada materia; el alumno ve solo sus materias.
- **App:** `miHorario()`, `tarjetaHorario()`, `proximaClase()`, chip de próxima clase en el inicio, fecha en la lista y en la pantalla de cada clase, estilos `.hor-*`. Ver «Horario de mis materias».
- **Pruebas (simulador, 390 px, reloj fijo):** 12 OK sin errores de JavaScript: llamada con token, «Ahora, hasta las 9:00» en el inicio, Cálculo sin chip, tarjeta antes de las unidades, 3 clases y 5 h, miércoles marcado, próxima clase ahora y después de clase (viernes 11:00), fecha de la clase publicada, sin la función en el servidor y alumno sin registros. Los simuladores anteriores (clases y el completo) siguen bien.

### 2026-12-29 22:10 (México) — Materias archivadas (solo servidor)
- **Pedido:** «Pedagogía eliminada, las otras archivadas».
- **Supabase:** `materia_unidades` tiene la columna nueva `archivada_en`. Pedagogía (era la materia del grupo de prueba 12F) se borró de la lista; Inglés I, VI, IX y Ética Profesional quedaron archivadas. `_mis_materias_impl` ya no le ofrece las archivadas al grupo de prueba: la cuenta 123456 ve solo CONTROLADORES LÓGICOS DE PROGRAMACIÓN y CÁLCULO DIFERENCIAL. Los alumnos reales siguen viendo las materias de sus propios registros, y los exámenes viejos conservan su número de unidades. La app no cambió: solo se corrigió el comentario de `index.html` que listaba las materias.

### 2026-12-29 13:30 (México) — Clases publicadas por el profesor en cada unidad
- **Pedido:** «¿qué verá el alumno en su aplicación?» → versión de cada clase para el alumno, que el profesor publica desde el Admin.
- **`index.html`:** `misClases()` (RPC `mis_clases`), `tarjetaClases()` en la pestaña de la unidad, `pantallaClase()` (mensaje, lo que vas a lograr, actividad y entrega, hojas, cómo te van a evaluar, para repasar), `pantallaMateria(m, preferida)` para regresar a la misma unidad, íconos Lucide nuevos (`presentation`, `target`, `file-text`, `circle-help`, `megaphone`) y estilos `.cl-*`.
- **Supabase:** columnas `alumno`, `alumno_grupos`, `alumno_materias`, `alumno_publicada_en` en `clases_ia`, RPC `mis_clases` y paso «1c» en `cerrar_ciclo` (migración `clases_version_alumno`).
- **Probado:** en el simulador (390 px): llamada con matrícula, materia y token; clases en su unidad (y no en la 3); tarjeta antes de la asistencia; pantalla de la clase con sus 5 partes, mensaje, entrega y total de 100 pts; hoja larga que se abre; Atrás a la misma unidad; servidor sin la RPC y materia sin clases; y el simulador completo anterior, sin errores de JavaScript. En Supabase con transacción revertida: el alumno de 5A la ve si es para todos o para 5A, no si es solo para 5B ni en otra materia ni ya despublicada; el grupo de prueba la ve; el guion nunca sale.

### 2026-12-24 15:30 (México) — Rediseño completo de la app del alumno
- **Pedido del profesor:** «un rediseño de la app de estudiantes tomando en cuenta su edad y que sea intuitiva y amigable y cero saturada de textos».
- **Qué cambió (solo la interfaz):** ver «Diseño de la app». Las materias pasan del menú de 3 rayas al inicio; la materia se ve por pestañas de unidad en vez de una columna larguísima; las 2 advertencias en rojo antes del examen son 3 tarjetas cortas; el examen tiene barra de avance y «Te faltan N» con botones que llevan a cada pregunta; el resultado sale en grande. Textos acortados (también los de error de acceso y del servidor).
- **Qué NO cambió:** las llamadas al servidor (`validar_acceso`, `crear_contrasena`, `mis_materias`, `consultar_asistencias`, `mis_calificaciones`, `mis_examenes`, `iniciar_intento`, `obtener_preguntas`, `guardar_progreso`, `calificar_examen` y las de práctica), la firma HMAC, el token de sesión, el reloj por hora de fin, el guardado de avance, los `-1` sin responder, la vigilancia anti-trampa (`Android.iniciarExamen` en el mismo punto, 300 ms después de cargar las preguntas) y la regla de no usar `alert()`/`confirm()`. La línea `SUPABASE_URL = "…"` sigue igual (la lee el workflow).
- **`MainActivity.java`:** `onBackPressed()` pregunta a `window.atras()` antes de cerrar la app; barra de estado y de navegación del color del fondo con íconos oscuros.
- **Probado** con un simulador (Playwright, 390 px, `fetch` y `window.Android` simulados): acceso con error, crear contraseña, inicio con 2 materias (puntos de clases y etiqueta de examen), materia con 3 unidades (pestañas, calificación aprobada y en curso, asistencias con retardos y justificada, «Ver fechas»), materia sin calificaciones, lista de exámenes (presentado, disponible, aún no abre, extraordinario pendiente), antes de empezar (normal, práctica, a medias), examen de 2 partes con texto de contexto, respuesta guardada (`guardar_progreso`), «Te faltan 2» con salto a la pregunta, entrega `[0,-1,-1]`, resultado; sin conexión en inicio, materia y exámenes; sesión vencida; examen ya presentado (no inicia la vigilancia); calificación fallida con reintento. Atrás: de materia regresa al inicio; durante el examen y al calificar no hace nada. Sin errores de JavaScript. `MainActivity.java` se compila en GitHub Actions.

### 2026-12-15 10:10 (México) — Exámenes de 50 minutos
- Cambio global pedido por el profesor: cada examen dura **50 minutos** (antes 60). En Supabase `duracion_examen()` ahora regresa 50 min (migración `duracion_examen_50_minutos`); los exámenes reales ya toman el tiempo del servidor, así que el cambio aplica en cuanto se abre un examen, con cualquier versión de la app.
- En esta app solo cambia la **prueba de práctica**, que no pasa por el servidor: su reloj empieza en 50 min.

- **12/dic/2026 — Ciclo escolar (solo Supabase; la app no cambia).** FullStatus tiene ahora el botón «Cerrar ciclo escolar» (`cerrar_ciclo`). Al apretarlo, todo el ciclo pasa al historial (esquema `historico`, que la API no expone), se vacían asistencias, calificaciones y exámenes presentados, y **todos los alumnos quedan inactivos** salvo el grupo de prueba (`config.grupo_prueba`). Un alumno inactivo ve «Matrícula no registrada» al entrar; vuelve a quedar activo solo en cuanto el profesor publica asistencias o calificaciones de un grupo del ciclo nuevo donde aparece, o le asigna un examen. Así la app muestra únicamente el ciclo nuevo. Ver el README de FullStatus, sección «Ciclo escolar».

- **10/dic/2026 (2) — La llave estable ya existe y es obligatoria.**
  - **Llave:** el profesor la generó en su PC (PKCS12, RSA 4096, alias `fullstatus-student`, 10 000 días de validez) con un script de PowerShell que también crea los 4 secretos (con `gh`) o abre la página para crearlos a mano.
  - **Workflow:** «Preparar llave de firma estable» pasa después de instalar Java y ahora **detiene el build** si falta un secreto, si el base64 no es válido (antes de decodificarlo se le quitan espacios y saltos de línea, por si se pegó en varias líneas), si la contraseña y el alias no abren la llave, o si en una llave PKCS12 `CMK_KEY_PASS` no es igual a `CMK_KEYSTORE_PASS`. Antes solo avisaba y seguía con una llave de un solo uso. «Verificar la firma del APK» ya no tiene rama de aviso: o el APK sale con la llave estable o el build falla.
  - **README:** se corrigió la descripción de `CMK_FIRMA_SECRETO`, que la confundía con la llave del APK (es la clave de firma de las llamadas, igual a `config.firma_secreto`).
  - **Llave cortada al pegarla:** los builds #40 y #41 se detuvieron. El nuevo diagnóstico (solo en el error; no imprime secretos: largo de cada uno, si traen espacios, tamaño y huella del archivo, estructura, `keytool` de cada JDK del runner y `openssl`) mostró que la contraseña (32) y el alias (18) llegaron bien, pero `CMK_KEYSTORE_B64` traía **exactamente 5,120 caracteres** de unos 5,800: al pegarlo en la página de GitHub se cortó. Ahora la llave puede ir en dos secretos, `CMK_KEYSTORE_B64` + `CMK_KEYSTORE_B64_2`, que el workflow une; y antes de `keytool` se revisa con `openssl asn1parse` que el archivo esté completo, con un error que lo dice tal cual. Probado en local con una llave de prueba RSA 4096 (5,824 caracteres): en dos mitades, con saltos CRLF, completa en una sola, cortada en 5,120 y con las mitades al revés.
  - **Primer APK con la llave estable: build #43** (10/dic, 12:25). La llave del profesor mide 5,824 caracteres en base64 y quedó en dos mitades de 2,912 (`CMK_KEYSTORE_B64` + `CMK_KEYSTORE_B64_2`). El paso de verificación dio la misma huella en el APK y en la llave, `ec0847a9…bf403462`, igual a la que imprimió `keytool` en la PC del profesor. Los builds #40 a #42 se detuvieron antes de compilar, así que no salió ningún APK con otra firma. Este APK pide desinstalar la app **una sola vez** en cada teléfono; los siguientes ya se instalan encima.
  - **Probado** en local con una llave de prueba: 7 casos del paso de preparación (todo bien con el base64 partido en líneas CRLF, falta un secreto, falta la llave, base64 roto, contraseña equivocada, alias equivocado, contraseñas distintas) y 3 de la verificación (misma llave, otra llave, sin llave).

- **10/dic/2026 — Firma estable: verificación en cada build.** Nuevo paso «Verificar la firma del APK» (huella SHA-256 del certificado; con llave estable, falla si el APK no salió firmado con ella). Sección «Firma estable del APK» con los 4 secretos. Pendiente: que el profesor genere la llave y cree los secretos.

- **8/dic/2026 — Apartado «Extraordinario 1» con un botón por unidad reprobada.**
  - **Pedido:** una vez presentados todos los remediales, si reprobó el de alguna unidad, que abajo aparezca el apartado Extraordinario 1 con los botones Unidad 1, Unidad 2, Unidad 3… según las unidades reprobadas.
  - **Supabase (migraciones `extraordinario_1_pendiente_por_unidad` y `restaurar_mis_examenes_impl_con_extraordinario_1`):** nueva `_extraordinarios_pendientes`, al estilo de `_remediales_pendientes`. Devuelve un Extraordinario 1 (tipo 3) por cada unidad cuyo **remedial quedó reprobado**, aunque el profesor todavía no haya creado el examen. **Puerta:** si al alumno le falta algún remedial por presentar, por abrir o por calificar, no se muestra nada. `mis_examenes` ahora mezcla base + remediales pendientes + extraordinarios pendientes. El rango 3 pasa a llamarse «Extraordinario 1» (antes «Extraordinario»), como en FullStatus.
  - **App (`index.html`):** los extraordinarios salen de la tarjeta de su unidad y se juntan abajo en su propio apartado, con borde ámbar y un renglón por unidad («Unidad 1», «Unidad 3»…), ordenados por unidad, con su botón cuando se pueden presentar y el motivo cuando no. Un extraordinario aún no cargado cuenta como pendiente en el resumen de arriba.
  - **Probado:** contra la base con alumnos reales (Arenas y Blanco Mauricio, que reprobaron el remedial de U3, ven «U3 Extraordinario 1»; Brenda y Carreón, que lo aprobaron con 8, no; Ana Karen, a quien le falta presentar el remedial, tampoco). La pantalla se revisó en Chrome a 412 px.
  - **Corrección el mismo día (`extraordinario_1_usa_tambien_el_remedial_en_linea`):** en la primera versión el Extraordinario 1 solo salía si el profesor ya había **publicado** la calificación del remedial, así que un alumno que acababa de contestarlo en la app no lo veía (caso real: Velázquez Rojo, 10B, 9/40 en el remedial de la Unidad 2 de INGLÉS IX). Ahora, si no hay calificación publicada, se usa el resultado del remedial contestado en la app, con el mismo tope de regularización; la publicada sigue mandando cuando existe.
  - **Falta el APK:** la parte visual (el apartado agrupado) no les llega hasta que repartas la versión nueva. La regla de cuándo aparece vive en el servidor y ya aplica para todos.

- **6/dic/2026 — Seguridad: el APK que se reparte ya es RELEASE, y `exigir_version` sale del rol anónimo.**
  - **El APK era de depuración.** El workflow compilaba `assembleDebug` y publicaba `apk/debug/*.apk` (los comentarios ya decían que debía ser release). Un APK depurable deja conectar un depurador por USB, leer la clave de firma de las llamadas y, en varias versiones de Android, abrir la consola del WebView durante el examen: desde ahí se apaga la vigilancia con `Android.terminarExamen()` y se leen las preguntas. Ahora compila `assembleRelease` (`isDebuggable = false`) y publica `apk/release/*.apk`.
  - **Falta la llave estable.** El secreto `CMK_KEYSTORE_B64` no existe en el repo, así que cada build firma el APK con una llave de depuración distinta: el APK nuevo **no se instala encima** del anterior (hay que desinstalar primero) y esa llave no sirve para la verificación de desarrollador de Google. El workflow avisa pero no se detiene. Pendiente: crear la llave con `keytool`, subirla en base64 como `CMK_KEYSTORE_B64` y agregar `CMK_KEYSTORE_PASS`, `CMK_KEY_ALIAS` y `CMK_KEY_PASS`.
  - **`exigir_version` ya no la puede llamar el rol `anon`** (migración `exigir_version_fuera_del_rol_anonimo`). Pedía `config.firma_secreto`, que viaja dentro del APK y se puede extraer: cualquiera podía subir `version_minima` y dejar a **todos** los alumnos fuera de los exámenes. Ahora solo `service_role`; el paso «Exigir esta versión como mínima» usa el secreto nuevo `CMK_SERVICE_ROLE_KEY` (Supabase > Project Settings > API > service_role).
  - **Se registra la versión del APK de cada alumno** (migración `registrar_version_apk_en_cada_llamada_firmada`). `_verificar_firma` guarda en `adopcion_apk.version_apk` la versión que viene dentro del HMAC (no se puede falsear) en cada llamada firmada. Sin ese dato no se podía subir `version_minima` sin arriesgarse a dejar alumnos fuera. El registro va en un bloque con captura de errores: nunca interrumpe un examen. Una versión `0` significa un APK anterior a octubre, de los que firman sin versión.
  - **Para que el cambio a release sirva de algo** hay que repartir el APK nuevo y, cuando todos lo tengan (se revisa en `adopcion_apk`), subir `version_minima` con el workflow: mientras siga en `0`, los APK depurables viejos y cualquier clon que firme con el formato antiguo siguen entrando.
  - **Pendiente de esa revisión:** la clave `FIRMA_SECRETO` sigue como cadena literal en el APK (`isMinifyEnabled = false`), así que un clon que firme llamadas sigue siendo posible; cerrarlo de verdad pide Play Integrity. También siguen abiertos `exigir_sesion = false`, `version_minima = 0`, los privilegios por defecto del rol anónimo sobre tablas nuevas y `supabase/pruebas_practica.sql` (sin aplicar, y concede `obtener_preguntas_prueba` sin firma ni sesión).

### 2026-11-29 (2) — 04:02 UTC (29/11 10:02 p. m., hora de México) — Pantalla de exámenes más organizada y reproductor de YouTube que ya no deja un cuadro negro mudo

- **Pantalla de exámenes (`pantallaExamenes`, `claseExamen`):** antes era una tarjeta grande por examen, con el nombre repetido y un botón «No disponible» en cada uno. Ahora hay **una tarjeta plegable por unidad** (abierta si hay algo disponible o pendiente; plegada si todo está presentado) con un chip de estado (Disponible / Pendiente / Presentado) y **una fila por examen** (Ordinario → Remedial → Extraordinarios): punto de color, tipo y el estado en una línea. **El botón solo aparece cuando el examen se puede presentar** («Comenzar» / «Continuar examen»). Arriba, un resumen («1 disponible · 2 pendientes · 3 presentados»). No cambia ninguna regla: los estados vienen igual de `mis_examenes`.
- **Reproductor de YouTube (`crearReproductor`):** un alumno veía el cuadro del video en negro sin ningún mensaje. Causa en el código: el aviso solo salía si la API no cargaba en 8 s o si el reproductor daba un error; si cargaba la API pero el reproductor nunca arrancaba (WebView viejo, red que bloquea YouTube) no pasaba nada. Ahora: `onReady` + temporizador de 10 s que muestra la causa probable y un botón **Reintentar** (vuelve a crear el reproductor y, si hace falta, a pedir la API); el mensaje incluye la versión del WebView y avisa si es antigua (`WEBVIEW_MINIMO` = Chrome 90); el reproductor se pide a `youtube-nocookie.com` (no depende de las cookies de terceros, apagadas por defecto en el WebView); `fs: 0` oculta la pantalla completa, que este WebView no soporta y dejaba la pantalla en negro. Los errores propios del video (2, 100, 101, 150) no ofrecen reintentar.
- **Probado** con un navegador simulado (jsdom): agrupación y apertura de unidades, un solo botón activo, resumen, y los escenarios del reproductor (listo a tiempo, cuadro negro mudo → mensaje + Reintentar, WebView Chrome 70, error 153 con reintento y 100 sin él, API que nunca carga sin duplicar la cola). **No** probado en un celular real; hay que actualizar el APK.

### 2026-11-28 (3) — Remedial automático por unidad reprobada, esté o no cargado el examen

- **Problema:** un alumno con las 3 unidades reprobadas (INGLÉS VI) no veía ningún botón de remedial, porque `mis_examenes` solo listaba exámenes que ya existían en la tabla `materias` y no había filas de remedial de INGLÉS VI.
- **Servidor (migración `mis_examenes_remediales_pendientes`):** `mis_examenes` ahora agrega, por cada unidad reprobada (calificación publicada con examen capturado y menor al mínimo) que no tenga fila de Remedial, una entrada «Remedial» con `estado = 'sin_examen'` y `id = null`. No se ofrece si ya aprobó en alguna etapa o ya tiene capturada la calificación del remedial (papel). Si el examen ya está cargado, sale el real, con su elegibilidad de siempre y sin duplicarse. Si el cálculo fallara, se devuelve la lista anterior.
- **`index.html` (`textoEstadoExamen`):** el remedial pendiente (`tipo === 2`, `sin_examen`) dice «Reprobaste esta unidad: te toca el remedial. Aún no está cargado; se habilitará en cuanto tu profesor lo publique.» Con una versión anterior de la app la entrada también aparece, con el aviso genérico.
- **Límite:** un examen que no existe no se puede iniciar, así que ese botón sigue desactivado hasta que el profesor cargue el remedial («Materia · Unidad N · Remedial» en `materias`, con preguntas activas). Cuando lo cargue, el botón se activa solo para los alumnos que reprobaron esa unidad, sin asignarlo uno por uno.
- **Probado** contra la base real con las matrículas 12345 (INGLÉS VI, 3 unidades reprobadas: aparecen los 3 remediales), 123457 (Pedagogía: el remedial cargado sale una sola vez, sin duplicado) y 24324002; no en un celular.

### 2026-11-28 (2) — El artifact del APK ahora se llama `FullStatus-Student-apk`

- **`.github/workflows/build.yml`:** el artifact se llamaba `checkmyknowledge-apk`, nombre de la versión 1.0. Solo cambia el nombre con que se descarga el APK desde la pestaña Actions; no afecta a la app instalada ni a las actualizaciones.
- **Sigue igual a propósito:** `applicationId` / `namespace` (`com.prismalmesh.checkmyknowledge`) y la carpeta del package. Cambiarlos haría que Android trate la app como otra distinta y los alumnos no podrían actualizar encima de la que ya tienen (ver «Nombres que NO cambiaron»).

### 2026-11-28 — Sesión del alumno: las lecturas mandan el token de `validar_acceso`

- **Por qué:** `mis_materias`, `consultar_asistencias`, `mis_calificaciones` y `mis_examenes` solo validaban que la matrícula existiera; cualquiera con la clave pública y una matrícula ajena podía leer sus calificaciones y asistencias.
- **`index.html`:** nueva `rpcAlumno()` (agrega `p_token` y, si el servidor responde «Sesión no válida», regresa al acceso una sola vez aunque fallen varias llamadas a la vez). `iniciarSesion` guarda `r.token` en `alumno.token`. Las cuatro lecturas usan `rpcAlumno`. El token no se guarda en disco.
- **Servidor (ya aplicado, migración `sesion_alumno_paso1_compatible`):** tabla `sesiones_alumno`, función interna `_exigir_sesion`, `p_token` opcional en las lecturas y `token` en la respuesta de `validar_acceso`. El interruptor `exigir_sesion` está **apagado**.
- **Para cerrar el hueco:** publicar esta versión, esperar a que los alumnos actualicen (o publicar con `[exigir]` para obligar la actualización) y entonces encender el interruptor: `update public.config set valor = 'true' where clave = 'exigir_sesion';`. Para revertir, `'false'`. **Este commit no lleva `[exigir]`.**
- **Pendiente:** `consultar_resultados` y `asistencias_alumno` también reciben `p_token`, pero esta app no las llama.
- **Probado** con `node` (sintaxis del script embebido y `rpcAlumno` con un `fetch` simulado: con token, sin token y token vencido); no en un celular.

### 2026-11-26 — Remedial y extraordinarios: estado «Aprobada en …», historial y tope de 8

- **`index.html` (`estadoDeUnidad` / `tarjetaCalificacion`):** la tarjeta de calificación de la unidad usa `estado` y `etapas` de `mis_calificaciones`. La calificación de la unidad **nunca se sustituye** por la de una etapa. Etiquetas: «En curso», «Aprobada», «Aprobada en Remedial/Extraordinario N» (`aprobada_en_etapa`), «En remedial» (reprobada, aún sin etapas), «Te toca otra oportunidad» (reprobó la última etapa; el aviso dice cuál sigue) y «Reprobada» (agotó Extraordinario 3). Si el servidor es de una versión anterior (sin `estado`) se ve como antes.
- **Historial de regularización:** una fila por etapa presentada (calificación publicada, «aprobó» / «no aprobó») que se queda visible aunque ya haya aprobado, con la nota «máximo N y no sustituyen la calificación de tu unidad» (N = `tope`, 8 por `config.tope_regularizacion`).
- **Sin cambios de servidor en esta versión:** todo viene de las migraciones del 26/nov (`calificaciones_etapa`, `publicar_etapas`, `mis_calificaciones`). El `versionCode` lo pone solo GitHub Actions; **este commit no lleva `[exigir]`**, así que no bloquea exámenes a quien tenga la versión anterior.
- **Probado** con `node` (7 casos con respuestas reales del servidor); no en un celular.

- **10/oct/2026 (2)** — Asistencias del alumno: la pantalla "Asistencias" de `index.html` ya muestra datos reales (totales por materia y detalle por fecha) con la función `consultar_asistencias`. Nueva tabla `asistencias` con RLS cerrada, llenada desde FullStatus de escritorio con `publicar_asistencias` (solo admins registrados en la tabla `admins`). Regla 12 ampliada.
- **10/oct/2026** — Renombre a **FullStatus Student** (versión 2.0 de CheckMyKnowledge): `android:label`, `rootProject.name`, título y encabezados de `index.html`, y este README. `applicationId`, `namespace`, carpeta del package y artifact del workflow se conservan. Repo nuevo `FullStatus-Student` con su propio secreto `CMK_FIRMA_SECRETO`.
- **2/oct/2026 (6)** — Identidad PRISMAL MESH en encabezados y documentación (regla 13).
- **2/oct/2026 (5)** — Acceso por **matrícula** validada en Supabase: tabla `alumnos` (RLS cerrada), funciones `validar_matricula` y `calificar_examen` nueva (recibe matrícula, reemplaza a la anterior), columnas `matricula` y `grupo` en `resultados`. `index.html` muestra nombre, matrícula y grupo en el encabezado fijo del examen.
- **2/oct/2026 (4)** — `index.html`: cada sección se muestra completa en una sola pantalla (todas sus preguntas), con navegación entre secciones; contexto mostrado una vez por bloque; temporizador de 60 min (`DURACION_MIN`) con entrega automática; preguntas sin responder se mandan como `-1`.
- **2/oct/2026 (3)** — `MainActivity`: `index.html` se carga con origen https (`origenBase()`) y DOM storage activo, para corregir el error de configuración del reproductor de YouTube.
- **2/oct/2026 (2)** — Importador: corregido `Logger is not defined`; solo ejecuta funciones sin parámetros (antes truena con `addQuestion(...)`); soporta `addPageBreakItem` como sección y links de YouTube dentro de `setHelpText`.
- **2/oct/2026** — `admin.html`: pestañas Materias y Secciones, selección y borrado masivo de preguntas, asignar/quitar secciones, soporte de video de YouTube y encabezados de sección en el script de importación, detección de operaciones bloqueadas por RLS.
- **1/oct/2026** — Modo depuración del sensor (`DEPURAR_SENSOR`), umbral de "cerca" a `min(rangoMax, 5 cm)`, reglas 1–3 y 10 del README.
