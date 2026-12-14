# Estado del proyecto

Última actualización: 14/12/2026.

## Prueba cerrada en Google Play

Google pide al menos 12 testers con opt-in durante 14 días seguidos antes de dejar
solicitar el acceso a producción.

| Dato | Valor |
|---|---|
| Testers con opt-in | 12 (mínimo exigido: 12; sin margen) |
| Inicio del periodo de 14 días | ≈ 13/12/2026 (pendiente de confirmar con la fecha exacta de Play Console) |
| Fin de los 14 días | ≈ 27/12/2026 (se recalcula con la fecha real) |
| Solicitud de producción | Se envía al cumplir los 14 días. Fecha de solicitud: pendiente |
| Producción estimada | ≈ primeros de enero de 2027: la revisión de Google puede tardar unos días |

Si alguien sale del grupo o del programa de pruebas, el número puede bajar de 12 y el
contador verse afectado. Mientras tanto no se quita a nadie del grupo de testers y se
buscan 2 o 3 testers más de margen.

## Copias de seguridad del servidor

- Diarias en el servidor (03:30), con 14 días de retención (`backend/deploy/backup.sh`).
- Semanales fuera del servidor: un ordenador del mantenedor descarga la copia más
  reciente los domingos a las 11:00 y guarda las 8 últimas.
  - Si el ordenador está dormido a esa hora, la copia se hace al despertar.
  - Si está apagado, esa semana se salta.
