# ControlLuzJarbis

Control de una luz por voz y botones desde una app Android. La app se conecta por Bluetooth a un **Arduino Uno** con un módulo **HC-05** (llamado `LUZACT`), que enciende y apaga una lámpara (un LED en el prototipo) y mide la luz del ambiente con un sensor LDR.

Proyecto de la asignatura **Aplicaciones Móviles para IoT (TI3V42)**, Unidades 2 y 3 · Inacap.

## Contenido

- [Funciones de la app](#funciones-de-la-app)
- [Estructura del repositorio](#estructura-del-repositorio)
- [Compilar e instalar la app](#compilar-e-instalar-la-app)
- [Cargar los programas del Arduino](#cargar-los-programas-del-arduino)
- [Protocolo](#protocolo)
- [Pines del Arduino](#pines-del-arduino)
- [Integrantes](#integrantes)

## Funciones de la app

- **Login.** La primera vez se crea un usuario y una contraseña; después se pide ingresar. La contraseña nunca se guarda en texto plano: se guarda su hash PBKDF2WithHmacSHA256 con sal aleatoria. Desde la pantalla principal se puede cerrar sesión.
- **Control.** Botones para encender (`ON`), apagar (`OFF`) y consultar el estado (`STAT`). La pantalla muestra el estado de la lámpara, la lectura del LDR y un monitor con las tramas enviadas y recibidas. Sin Arduino conectado, los botones funcionan en modo simulado.
- **Voz.** Con el botón del micrófono se dicen órdenes en español: «enciende», «apaga» o «estado».
- **Conexión estable.** Mientras hay conexión, la app consulta el estado cada 3 segundos (latido). Si la conexión se pierde, reintenta conectarse cada 5 segundos mientras la app esté abierta.
- **Historial.** Las lecturas se guardan en el teléfono con Room: la primera de cada conexión y cada cambio de la luz. La pantalla **Historial** muestra los últimos 20 registros.
- **Datos sin conexión.** Mientras no hay enlace, el Arduino guarda una lectura cada 30 segundos (hasta 32 lecturas, unos 16 minutos). Al reconectarse, la app las pide con el comando `LOG` y las guarda en el historial con su hora real.
- **Sincronización con Firebase.** Los registros se suben a Firebase Firestore (colección `registros`) cuando hay internet: al abrir la app, al guardar un registro nuevo y cuando vuelve la conexión. En el historial, `✓` marca lo ya subido y `…` lo pendiente.

## Estructura del repositorio

```
app/                         App Android (Kotlin)
  google-services.json       Configuración de Firebase
  src/main/java/.../         Pantallas, protocolo, Room y sincronización
arduino/
  nodo_actuador/             Programa del prototipo físico (HC-05 en D10/D11)
  nodo_actuador_tinkercad/   El mismo programa, preparado para Tinkercad
  puente_AT_hc05/            Configura el HC-05 una sola vez
```

## Compilar e instalar la app

**Requisitos**

- Android Studio con el SDK de Android (API 37).
- Un teléfono con Android 8.0 o superior, con Bluetooth y micrófono.
- El archivo `app/google-services.json` del proyecto de Firebase (ya incluido) y una base de datos Firestore creada en ese proyecto.

**Con Android Studio**

1. Abrir la carpeta del repositorio en Android Studio y esperar a que termine de sincronizar Gradle.
2. Conectar el teléfono por USB con la depuración USB activada (Ajustes → Acerca del teléfono → tocar 7 veces «Número de compilación»; luego Opciones de desarrollador → Depuración por USB).
3. Presionar **Run**.

**Desde la terminal**

```bash
./gradlew assembleDebug
```

El APK queda en `app/build/outputs/apk/debug/app-debug.apk`. Para instalarlo con el teléfono conectado:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

También se puede copiar el APK al teléfono, abrirlo desde el gestor de archivos y permitir la instalación de apps de origen desconocido.

**Antes de usarla:** emparejar el HC-05 `LUZACT` en Ajustes → Bluetooth del teléfono. La app solo se conecta a dispositivos ya emparejados.

## Cargar los programas del Arduino

Los programas se cargan con el **Arduino IDE** en un Arduino Uno. El monitor serie trabaja a **9600 baud**.

**1. Configurar el HC-05 (una sola vez): `arduino/puente_AT_hc05/`**

1. Cargar `puente_AT_hc05.ino` con el HC-05 desconectado de 5 V.
2. Mantener apretado el botón del HC-05 y conectar su 5 V. Su LED debe parpadear lento (cada 2 s): está en modo AT.
3. Abrir el monitor serie a 9600 baud con «Ambos NL & CR».
4. Enviar los comandos uno por uno (cada uno responde `OK`):
   ```
   AT
   AT+ROLE=0
   AT+NAME=LUZACT
   AT+PSWD="<PIN del equipo>"
   AT+UART=9600,0,0
   ```
   Para verificar: `AT+NAME?`, `AT+PSWD?` y `AT+UART?`. Si `AT+PSWD` responde `ERROR`, probar sin comillas. El PIN no se escribe en el repositorio: se comparte solo dentro del equipo.
5. Desconectar el 5 V del HC-05 y volver a conectarlo sin apretar el botón (el LED parpadea rápido).

**2. Programa del prototipo: `arduino/nodo_actuador/`**

Cargar `nodo_actuador.ino` en el Arduino Uno con el cableado de la [tabla de pines](#pines-del-arduino). Al arrancar, la lámpara parte apagada y el LED rojo queda encendido hasta recibir la primera trama válida.

**3. Simulación: `arduino/nodo_actuador_tinkercad/`**

Es el mismo programa con `#define TINKERCAD 1`. En Tinkercad el enlace usa los pines 0 y 1 (el monitor serie) en lugar del HC-05, y las tramas se pueden escribir a mano en el monitor.

## Protocolo

Texto ASCII a 9600 bps. Cada trama termina en salto de línea (`\n`) y sus campos se separan con `|`.

| Dirección | Trama | Detalle |
|---|---|---|
| App → Arduino | `C\|<seq>\|<CMD>` | `seq` de 1 a 255; `CMD` = `ON`, `OFF`, `STAT` o `LOG` |
| Arduino → App | `R\|<seq>\|<STATE>\|<ADC>` | `STATE` = `ON` u `OFF`; `ADC` del LDR, de 0 a 1023 (más luz, número más alto) |
| Arduino → App | `R\|0\|ERR\|<ADC>` | Trama ilegible o rechazada: la lámpara no cambia |
| Arduino → App | `L\|<segundos_atras>\|<ON/OFF>\|<ADC>` | Una lectura guardada sin conexión (respuesta a `LOG`) |

**Ejemplos**

```
C|12|ON      ->  R|12|ON|340
C|13|STAT    ->  R|13|ON|338
C|14|XYZ     ->  R|0|ERR|338
```

**Checksum `*HH`.** La app agrega `*HH` al final de cada trama, antes del `\n`. `HH` es el XOR de todos los caracteres anteriores, en hexadecimal de 2 dígitos en mayúscula. Si la orden trae checksum, el Arduino lo valida y responde también con checksum. Una trama con checksum incorrecto se rechaza: el Arduino responde `ERR` y la app descarta la línea. Una trama sin `*` se acepta igual.

```
C|12|ON*41   ->  R|12|ON|340*1B
C|12|ON*99   ->  R|0|ERR|340*..   (checksum incorrecto)
```

**Seq repetido.** Si llega dos veces el mismo `seq`, el Arduino reenvía la respuesta anterior y la lámpara no se vuelve a mover.

**Comando `LOG`.** Después de 5 segundos sin tramas válidas, el Arduino considera perdido el enlace y empieza a guardar una lectura cada 30 segundos, en un buffer circular de 32 registros. Al recibir `C|<seq>|LOG` envía lo guardado, del más antiguo al más nuevo, y cierra con la respuesta normal. Después vacía el buffer:

```
C|20|LOG  ->  L|95|OFF|512
              L|65|OFF|498
              L|35|ON|610
              R|20|ON|605
```

La app envía `LOG` cada vez que se conecta o se reconecta al Arduino.

## Pines del Arduino

| Pin | Conexión | Función |
|---|---|---|
| 5V | HC-05 VCC y divisor del LDR | Alimentación (los 5 V del USB) |
| GND | HC-05 GND, LEDs, divisores | Tierra común |
| D10 | HC-05 TX | Recepción Bluetooth (SoftwareSerial RX) |
| D11 | 1 kΩ → HC-05 RX, y 2 kΩ (dos de 1 kΩ en serie) de HC-05 RX a GND | Transmisión Bluetooth; el divisor baja 5 V a 3,3 V |
| D7 | 220 Ω → LED amarillo → GND | Lámpara |
| D8 | 220 Ω → LED verde → GND | Indica lámpara encendida |
| D9 | 220 Ω → LED rojo → GND | Sin enlace (fijo) o trama inválida (parpadeo de 300 ms) |
| A0 | 5V → LDR → A0 → 10 kΩ → GND | Sensor de luz (ADC de 0 a 1023) |

En la versión de Tinkercad, el enlace usa los pines 0 (RX) y 1 (TX) en vez de D10 y D11. Todo el circuito funciona con los 5 V del USB; nunca se conecta a 220 V.

## Integrantes

| Integrante | Rol |
|---|---|
| Bastián Verdejo | App |
| Franck Castillo | Arquitectura, seguridad y entrega |
| Javier Valdebenito | Firmware y hardware |
