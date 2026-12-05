/*
  Nodo actuador - VERSION FINAL (simulacion Tinkercad)
  Asignatura: Aplicaciones Moviles para IoT · TI3V42 · Unidades 2 y 3
  Proyecto: ControlLuzJarbis
  Equipo: Bastian Verdejo (app), Javier Valdebenito (firmware/hardware),
          Franck Castillo (arquitectura, seguridad y entrega)
  Placa: Arduino Uno R3 (ATmega328P)

  Este mismo codigo sirve para Tinkercad: cambiar TINKERCAD a 1 (abajo).
    TINKERCAD 0 -> fisico: HC-05 "LUZACT" en D10/D11, LED lampara en D7.
    TINKERCAD 1 -> simulacion: enlace por pines 0/1, LED en D7 (activo en HIGH).

  ---------------------------------------------------------------------------
  PROTOCOLO (9600 bps, cada trama termina en \n)
  ---------------------------------------------------------------------------
  App -> Arduino:   C|<seq>|<CMD>          seq de 1 a 255
                    CMD = ON | OFF | STAT | LOG
  Arduino -> App:   R|<seq>|<STATE>|<ADC>  STATE = ON | OFF, ADC de 0 a 1023
  Error:            R|0|ERR|<ADC>          trama ilegible: la lampara NO cambia

  Checksum opcional (integridad): si la app agrega "*HH" al final, donde HH es
  el XOR de todos los caracteres anteriores en hexadecimal, el Arduino lo valida
  y responde tambien con checksum. Sin "*HH" funciona igual que antes, asi que
  la app actual no se rompe.
    C|12|ON*41  ->  R|12|ON|340*1B
    C|12|ON*99  ->  R|0|ERR|340*..   (checksum incorrecto: se rechaza)

  Seq repetido: se reenvia la respuesta anterior y la lampara no se vuelve a mover.

  Registro sin conexion (comando LOG):
    Mientras no hay enlace (5 s sin trama valida), el Arduino guarda una lectura
    del LDR cada 30 s en un buffer circular de 32 registros (16 minutos).
    Al recibir C|<seq>|LOG envia lo guardado, del mas antiguo al mas nuevo:
      L|<segundos_atras>|<ON/OFF>|<ADC>
    y cierra con la respuesta normal R|<seq>|<STATE>|<ADC>. El buffer se vacia.

  LED rojo (D9): encendido al arrancar y mientras no hay enlace; parpadea
  300 ms ante una trama invalida.
  Al perder el enlace la lampara queda en el ultimo estado ordenado.
  Al encender, la lampara parte apagada.

  ---------------------------------------------------------------------------
  CABLEADO FISICO
  ---------------------------------------------------------------------------
    HC-05 VCC -> 5V          HC-05 GND -> GND
    HC-05 TX  -> D10
    D11 -> 1 kOhm -> HC-05 RX ; dos de 1 kOhm en serie desde HC-05 RX a GND (baja 5 V a 3,3 V)
    D7  -> 220 Ohm -> LED amarillo (lampara) -> GND
    D8  -> 220 Ohm -> LED verde (lampara encendida) -> GND
    D9  -> 220 Ohm -> LED rojo (sin enlace / error) -> GND
    A0  -> divisor: 5V -> LDR -> A0 -> 10 kOhm -> GND   (mas luz = ADC SUBE)
    Todo funciona con los 5 V del USB. Nunca 220 V.

  Monitor serie (solo fisico): 9600 baud, muestra el trafico RX/TX.
*/

#define TINKERCAD 1

#include <string.h>
#include <stdio.h>

#if TINKERCAD
  #define LINK Serial
  static const bool LAMP_ACTIVE_LOW = false;   // LED de Tinkercad: activo en HIGH
#else
  #if !defined(__AVR_ATmega328P__)
  #error Cargar este archivo solo en Arduino Uno.
  #endif
  #include <SoftwareSerial.h>
  SoftwareSerial btLink(10, 11);                // RX = D10 (TX del HC-05), TX = D11
  #define LINK btLink
  static const bool LAMP_ACTIVE_LOW = false;  // LED como lampara: activo en HIGH
#endif

static const uint8_t PIN_LAMP = 7;
static const uint8_t PIN_LED_LAMP = 8;
static const uint8_t PIN_LED_FAIL = 9;
static const uint8_t PIN_LDR = A0;

static const unsigned long LINK_TIMEOUT_MS = 5000;   // sin trama valida = sin enlace
static const unsigned long LINE_IDLE_MS = 100;       // cierra trama sin \n tras 100 ms
static const unsigned long ERR_BLINK_MS = 300;
static const unsigned long LOG_PERIOD_MS = 30000;    // una lectura cada 30 s sin enlace
static const uint8_t LOG_SIZE = 32;                  // 32 x 7 bytes = 224 bytes de RAM

struct LogEntry {
  unsigned long sec;     // segundo en que se tomo (desde el arranque)
  uint16_t adc;
  uint8_t on;
};

LogEntry logBuf[LOG_SIZE];
uint8_t logHead = 0;     // proxima posicion a escribir
uint8_t logCount = 0;
unsigned long lastLogAt = 0;
bool wasLost = false;

char line[40];
uint8_t lineLen = 0;
bool lineOverflow = false;
unsigned long lastCharAt = 0;

char lastReply[40];
int lastSeq = -1;
bool lampOn = false;
bool everRx = false;
unsigned long lastRxAt = 0;
bool replyCk = false;    // responder con checksum (si la orden lo traia)
bool errBlink = false;
unsigned long errAt = 0;

// ---------------------------------------------------------------- utilidades

static void dbg(const __FlashStringHelper* tag, const char* text) {
#if !TINKERCAD
  Serial.print(tag);
  Serial.print(text);
#else
  (void)tag;
  (void)text;
#endif
}

static uint8_t xorOf(const char* s, size_t n) {
  uint8_t x = 0;
  for (size_t i = 0; i < n; i++) {
    x ^= (uint8_t)s[i];
  }
  return x;
}

static int hexVal(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  return -1;
}

// Si la trama trae "*HH", lo valida y lo quita. Devuelve false si no cuadra.
static bool stripChecksum(char* frame) {
  char* star = strchr(frame, '*');
  if (star == NULL) {
    return true;
  }
  if (strlen(star) != 3) {
    return false;
  }
  int hi = hexVal(star[1]);
  int lo = hexVal(star[2]);
  if (hi < 0 || lo < 0) {
    return false;
  }
  if ((uint8_t)((hi << 4) | lo) != xorOf(frame, (size_t)(star - frame))) {
    return false;
  }
  *star = '\0';
  return true;
}

// Envia una linea; agrega "*HH" si la orden venia con checksum.
static void sendLine(const char* body, bool remember) {
  char out[40];
  int n;
  if (replyCk) {
    n = snprintf(out, sizeof(out), "%s*%02X\n", body, xorOf(body, strlen(body)));
  } else {
    n = snprintf(out, sizeof(out), "%s\n", body);
  }
  if (n <= 0 || n >= (int)sizeof(out)) {
    return;
  }
  LINK.print(out);
  dbg(F("TX "), out);
  if (remember) {
    memcpy(lastReply, out, (size_t)n + 1);
  }
}

static void transmit(int seq, const char* state, bool remember) {
  char body[32];
  snprintf(body, sizeof(body), "R|%d|%s|%d", seq, state, analogRead(PIN_LDR));
  sendLine(body, remember);
}

// ------------------------------------------------------------------ actuador

static void writeLamp(bool on) {
  lampOn = on;
  bool levelHigh = (on != LAMP_ACTIVE_LOW);
  digitalWrite(PIN_LAMP, levelHigh ? HIGH : LOW);
  digitalWrite(PIN_LED_LAMP, on ? HIGH : LOW);
}

// ------------------------------------------------------------ registro (LOG)

static void addLog() {
  logBuf[logHead].sec = millis() / 1000UL;
  logBuf[logHead].adc = (uint16_t)analogRead(PIN_LDR);
  logBuf[logHead].on = lampOn ? 1 : 0;
  logHead = (uint8_t)((logHead + 1) % LOG_SIZE);
  if (logCount < LOG_SIZE) {
    logCount++;                       // lleno: se pisa el registro mas antiguo
  }
}

static void dumpLog() {
  unsigned long nowSec = millis() / 1000UL;
  for (uint8_t i = 0; i < logCount; i++) {
    uint8_t idx = (uint8_t)((logHead + LOG_SIZE - logCount + i) % LOG_SIZE);
    char body[32];
    snprintf(body, sizeof(body), "L|%lu|%s|%u",
             nowSec - logBuf[idx].sec,
             logBuf[idx].on ? "ON" : "OFF",
             (unsigned int)logBuf[idx].adc);
    sendLine(body, false);
  }
  logCount = 0;
}

// ------------------------------------------------------------------- tramas

static bool parseCommand(const char* frame, int* seq, char* verb) {
  if (frame[0] != 'C' || frame[1] != '|') {
    return false;
  }
  const char* p = frame + 2;
  if (*p < '0' || *p > '9') {
    return false;
  }
  int value = 0;
  while (*p >= '0' && *p <= '9') {
    value = value * 10 + (*p - '0');
    if (value > 255) {
      return false;
    }
    p++;
  }
  if (value == 0 || *p != '|') {
    return false;
  }
  p++;
  if (strcmp(p, "ON") != 0 && strcmp(p, "OFF") != 0 &&
      strcmp(p, "STAT") != 0 && strcmp(p, "LOG") != 0) {
    return false;                     // lista blanca: cualquier otro verbo es ERR
  }
  *seq = value;
  strcpy(verb, p);
  return true;
}

static void rejectLine() {
  transmit(0, "ERR", false);
  errBlink = true;
  errAt = millis();
}

static void handleLine(char* frame) {
  replyCk = (strchr(frame, '*') != NULL);
  dbg(F("RX "), frame);
  dbg(F("\n"), "");

  int seq = 0;
  char verb[8];
  if (!stripChecksum(frame) || !parseCommand(frame, &seq, verb)) {
    rejectLine();
    return;
  }

  everRx = true;
  lastRxAt = millis();

  if (seq == lastSeq) {
    LINK.print(lastReply);            // repeticion: misma respuesta, lampara quieta
    dbg(F("TX repeticion "), lastReply);
    return;
  }

  if (strcmp(verb, "ON") == 0) {
    writeLamp(true);
    transmit(seq, "ON", true);
  } else if (strcmp(verb, "OFF") == 0) {
    writeLamp(false);
    transmit(seq, "OFF", true);
  } else if (strcmp(verb, "LOG") == 0) {
    dumpLog();
    transmit(seq, lampOn ? "ON" : "OFF", true);
  } else {
    transmit(seq, lampOn ? "ON" : "OFF", true);
  }
  lastSeq = seq;
}

static void endLine() {
  if (lineOverflow) {
    replyCk = false;
    rejectLine();                     // linea demasiado larga: ERR, lampara quieta
  } else if (lineLen > 0) {
    line[lineLen] = '\0';
    handleLine(line);
  }
  lineLen = 0;
  lineOverflow = false;
}

// -------------------------------------------------------------- setup / loop

void setup() {
  // Nivel de reposo ANTES de declarar la salida: la lampara arranca apagada.
  digitalWrite(PIN_LAMP, LAMP_ACTIVE_LOW ? HIGH : LOW);
  pinMode(PIN_LAMP, OUTPUT);
  pinMode(PIN_LED_LAMP, OUTPUT);
  pinMode(PIN_LED_FAIL, OUTPUT);
  writeLamp(false);
  digitalWrite(PIN_LED_FAIL, HIGH);   // sin enlace hasta la primera trama valida

#if TINKERCAD
  Serial.begin(9600);
#else
  Serial.begin(9600);
  btLink.begin(9600);
  Serial.println(F("Nodo actuador listo (LUZACT, 9600). Lampara en OFF."));
#endif
}

void loop() {
  while (LINK.available() > 0) {
    char c = (char)LINK.read();
    lastCharAt = millis();
    if (c == '\r') {
      continue;
    }
    if (c == '\n') {
      endLine();
    } else if (!lineOverflow) {
      if (lineLen < sizeof(line) - 1) {
        line[lineLen++] = c;
      } else {
        lineOverflow = true;          // se descarta el resto hasta el \n
      }
    }
  }

  unsigned long now = millis();

  // Trama sin salto de linea (Monitor de Tinkercad): se cierra tras 100 ms
  if ((lineLen > 0 || lineOverflow) && now - lastCharAt > LINE_IDLE_MS) {
    endLine();
  }

  bool linkLost = !everRx || (now - lastRxAt > LINK_TIMEOUT_MS);

  // Registro sin conexion: una lectura al perder el enlace y luego cada 30 s
  if (linkLost && (!wasLost || now - lastLogAt >= LOG_PERIOD_MS)) {
    addLog();
    lastLogAt = now;
  }
  wasLost = linkLost;

  bool errOn = errBlink && (now - errAt < ERR_BLINK_MS);
  if (!errOn) {
    errBlink = false;
  }
  digitalWrite(PIN_LED_FAIL, (linkLost || errOn) ? HIGH : LOW);
}
