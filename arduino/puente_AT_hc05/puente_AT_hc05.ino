/*
  Puente AT para configurar el HC-05 como "LUZACT"
  Proyecto ControlLuzJarbis · TI3V42
  Se usa UNA vez, antes de cargar nodo_actuador.ino.

  Cableado (el mismo del prototipo):
    HC-05 VCC -> 5V   GND -> GND   TX -> D10
    D11 -> 1 kOhm -> HC-05 RX ; 2 kOhm desde HC-05 RX a GND

  Pasos:
    1. Cargar este programa con el HC-05 DESCONECTADO de 5V.
    2. Mantener apretado el boton del HC-05 (o EN/KEY a 3,3V) y conectar su 5V.
       Su LED debe parpadear LENTO (cada 2 s) = modo AT.
    3. Monitor serie: 9600 baud y "Ambos NL & CR".
    4. Escribir los comandos, uno por uno (cada uno responde OK):
         AT                       -> OK (comunicacion correcta)
         AT+ORGL                  -> vuelve a fabrica (opcional)
         AT+ROLE=0                -> esclavo
         AT+NAME=LUZACT           -> nombre EXACTO que busca la app
         AT+PSWD="5823"           -> PIN propio (ejemplo; elegir otro, NO 1234)
                                     si responde ERROR, probar sin comillas
         AT+UART=9600,0,0         -> 9600 bps, igual que el firmware
         AT+NAME?  AT+PSWD?  AT+UART?   -> verificar
    5. Desconectar 5V del HC-05, volver a conectarlo sin apretar el boton
       (LED parpadea RAPIDO) y cargar nodo_actuador.ino.

  El PIN no se sube a GitHub: se comparte solo dentro del equipo.
*/

#include <SoftwareSerial.h>

SoftwareSerial bt(10, 11);   // RX = D10, TX = D11

void setup() {
  Serial.begin(9600);
  bt.begin(38400);           // el modo AT del HC-05 trabaja a 38400
  Serial.println(F("Puente AT listo. Escribe AT y presiona Enviar."));
}

void loop() {
  if (bt.available()) {
    Serial.write(bt.read());
  }
  if (Serial.available()) {
    bt.write(Serial.read());
  }
}
