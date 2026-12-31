# spix

Dictado por voz para Android. Cuando hay un teclado abierto aparece una burbuja con un micrófono. Al tocarla graba la voz, y al tocarla otra vez escribe el texto en el campo que esté activo.

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figuras/dictado-movil.svg">
  <img src="docs/figuras/dictado.svg" width="100%" alt="Animación de un dictado. La persona dice «te mando el presupuesto mañana no perdón pasado mañana a primera hora», la aplicación tacha «mañana no perdón» y escribe «Te mando el presupuesto pasado mañana a primera hora.»">
</picture>
</p>

La aplicación se llama FreeFlow en el móvil. Transcribe la voz con los modelos Whisper de Groq y usa la clave gratuita de cada persona. Está escrita en Kotlin y el APK ocupa 111 kB.

## Recorrido de un dictado

<p>
<picture>
  <source media="(max-width: 600px)" srcset="docs/figuras/recorrido-movil.svg">
  <img src="docs/figuras/recorrido.svg" width="100%" alt="Esquema del recorrido. El audio pasa del micrófono a Whisper large v3, después a gpt-oss-20b y termina en el campo de texto. Hay un desvío por Whisper large v3 turbo si se produce un error 429, 404 o 5xx, y otro que evita gpt-oss-20b en dictados de hasta 4 palabras.">
</picture>
</p>

La aplicación comprime la voz en AAC y la envía a Groq con la clave guardada en el móvil. Diez segundos de audio ocupan unos 33 kB. Whisper large v3 los transcribe, y gpt-oss-20b quita las muletillas, corrige la puntuación y aplica las correcciones hechas al hablar.

Si Whisper large v3 ha llegado a su límite de uso o devuelve un error del servidor, la aplicación repite la petición con la versión turbo. Los dictados de hasta cuatro palabras se escriben sin refinar, así que gastan una sola petición.

Cuando un dictado falla por un problema de conexión o de Groq, el móvil guarda el último audio durante 24 horas. Se puede reintentar desde la pantalla principal.

## Estados de la burbuja

| Estado | Significado |
| :-: | :-- |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-lista-oscuro.svg"><img src="docs/figuras/burbuja-lista-claro.svg" width="80" alt="Burbuja con un micrófono"></picture><br>Lista | Un toque empieza a grabar. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-grabando-oscuro.svg"><img src="docs/figuras/burbuja-grabando-claro.svg" width="80" alt="Disco rojo con un aspa pequeña"></picture><br>Grabando | El halo sigue el volumen de la voz. Un toque en el disco termina la grabación y un toque en el aspa la cancela. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-transcribiendo-oscuro.svg"><img src="docs/figuras/burbuja-transcribiendo-claro.svg" width="80" alt="Burbuja con un arco que gira"></picture><br>Transcribiendo | Groq está procesando el audio. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-escrito-oscuro.svg"><img src="docs/figuras/burbuja-escrito-claro.svg" width="80" alt="Burbuja con una marca de verificación"></picture><br>Escrito | El texto ya está en el campo. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-sin-voz-oscuro.svg"><img src="docs/figuras/burbuja-sin-voz-claro.svg" width="80" alt="Burbuja con una exclamación ámbar"></picture><br>Sin voz | No se ha detectado voz en la grabación. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-error-oscuro.svg"><img src="docs/figuras/burbuja-error-claro.svg" width="80" alt="Burbuja con una exclamación roja"></picture><br>Error | El dictado ha fallado. Un aviso sobre el teclado indica el motivo. |
| <picture><source media="(prefers-color-scheme: dark)" srcset="docs/figuras/burbuja-configurar-oscuro.svg"><img src="docs/figuras/burbuja-configurar-claro.svg" width="80" alt="Burbuja con un punto ámbar en la esquina"></picture><br>Sin configurar | Falta la clave de Groq o el permiso del micrófono. |

La burbuja se mueve arrastrándola. Si se mantiene pulsada, se oculta hasta que se cierra el teclado.

## Pantallas

La interfaz toma los colores del tema del móvil a partir de Android 12, en modo claro y en modo oscuro.

<p>
  <img src="docs/capturas/dictado.webp" width="32%" alt="Grabación de un dictado en la aplicación Mensajes, con la burbuja roja sobre el teclado">
  <img src="docs/capturas/principal.webp" width="32%" alt="Pantalla principal de FreeFlow con el historial de dictados">
  <img src="docs/capturas/ajustes.webp" width="32%" alt="Pantalla de ajustes de FreeFlow">
</p>

## Instalación

Hace falta un móvil con Android 8 o posterior.

1. Descarga el APK de la [última versión](https://github.com/SodaFMR/spix/releases/latest) y ábrelo en el móvil.
2. Crea una clave en la [consola de Groq](https://console.groq.com/keys) y guárdala en la aplicación.
3. Permite el micrófono.
4. Activa el servicio de accesibilidad. La aplicación lo usa para saber cuándo hay un teclado abierto y para escribir el texto.

Si Android muestra «Ajuste restringido» en el último paso, abre Ajustes, Aplicaciones, FreeFlow, toca los tres puntos y elige «Permitir ajustes restringidos».

Android rechaza la instalación si el móvil ya tiene una copia firmada con otra clave. En ese caso hay que desinstalar antes la copia anterior, y con ella se borran la clave de Groq y el historial.

## Consumo

| Medida | 0.1.0 | 0.2.0 |
| :-- | --: | --: |
| Tamaño del APK | 142,7&nbsp;kB | 111,5&nbsp;kB |
| CPU durante 60 s sin teclado | 1,3&nbsp;ms | 0,4&nbsp;ms |
| CPU al abrir y cerrar el teclado diez veces | 28 a 29&nbsp;ms | 124 a 154&nbsp;ms |

Las medidas de CPU se tomaron en un emulador de Android. La batería que gasta en un móvil está sin medir. La versión 0.2.0 trabaja más al abrir el teclado, y en esa misma prueba la burbuja de la 0.1.0 no llegaba a reaccionar.

## Desarrollo

El código está en [`freeflow-mobile`](freeflow-mobile). Para compilarlo hacen falta JDK 17 y el SDK de Android con la plataforma 36. Gradle busca el SDK en la variable `ANDROID_HOME`.

```sh
cd freeflow-mobile
./gradlew testDebugUnitTest lintDebug
./gradlew assembleRelease
```

El APK queda en `app/build/outputs/apk/release/app-release.apk`. Si no existe `keystore.properties`, Gradle lo firma con la clave de depuración del ordenador. Un APK compilado en otro ordenador lleva otra firma y Android no lo acepta como actualización.

| Paquete | Contenido |
| :-- | :-- |
| `audio` | Grabación en AAC, 16 kHz y mono |
| `core` | Lógica sin dependencias de Android, con pruebas unitarias |
| `data` | Ajustes, clave cifrada, historial y audio pendiente |
| `dictation` | Transcripción, refinado y reintentos |
| `groq` | Cliente HTTP y límites de uso |
| `service` | Servicio de accesibilidad, burbuja y escritura del texto |
| `ui` | Pantallas |

Las figuras de esta página se generan con [`docs/figuras/generar.py`](docs/figuras/generar.py).

## Versiones

Cada versión tiene una etiqueta en Git. La `v0.1.0` conserva el código original y la `v0.2.0` reúne los cambios hechos después. GitHub muestra la [comparación entre las dos](https://github.com/SodaFMR/spix/compare/v0.1.0...v0.2.0).

## Origen y licencia

La aplicación adapta a Android las instrucciones y las opciones de los modelos de [FreeFlow](https://github.com/zachlatta/freeflow), de Zach Latta, publicado con licencia MIT. El texto de la licencia está en [`FreeFlow-MIT.txt`](freeflow-mobile/licenses/FreeFlow-MIT.txt). La versión 0.1.0 la hizo un amigo.
