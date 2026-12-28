# Revisión legal y de cumplimiento (checklist por mercado)

> **Aviso:** esto no es asesoramiento legal. No soy abogado. Es un mapa de los temas y obligaciones típicas para que puedas tomar decisiones informadas y preparar la consulta con un abogado especializado **en cada mercado** antes de lanzar. Una app de fotos privadas cifradas, en la que alguien puede guardar también imágenes íntimas, tiene un riesgo regulatorio alto: el cumplimiento es un requisito de primer día, no un agregado.

## Por qué este producto es sensible

Guarda cualquier foto privada, sin saber qué muestra. Algunas pueden contener **datos personales de categoría especial** (salud, creencias, vida sexual), y un mal uso toca leyes de protección de datos, de difusión no consentida de imágenes íntimas (NCII), de verificación de edad y políticas de tiendas de apps. El diseño ayuda (E2EE, minimización, borrado unilateral por crypto-shredding), pero no exime del marco legal.

## 1. Verificación de edad (18+)

- Requisito central: impedir el acceso de menores y poder demostrar que se hace un esfuerzo razonable. DOB autodeclarada **no** alcanza en mercados estrictos.
- Tendencia regulatoria de *age assurance* para contenido adulto: varios estados de EE.UU. con leyes de verificación de edad; Reino Unido (Online Safety Act) y UE empujando verificación robusta.
- Acción: integrar proveedor KYC antes del lanzamiento (ver `docs/AGE-VERIFICATION.md`), con gating en el backend y minimización (guardar veredicto, no el documento).

## 2. Protección de datos

Marcos a considerar según dónde estén tus usuarios:

- **UE/EEE — GDPR** y **Reino Unido — UK GDPR.** Las fotos que revelan salud, creencias o vida sexual son categoría especial (art. 9). Como no se puede saber cuáles son, conviene tratarlas todas con ese nivel: requiere base legal reforzada (normalmente **consentimiento explícito**), **DPIA** (evaluación de impacto) obligatoria por el alto riesgo, posible necesidad de **DPO** y de **representante en la UE**, derechos del titular (acceso, borrado, portabilidad), notificación de brechas (72 h), y reglas de **transferencia internacional** (dónde está el hosting/KMS).
- **Argentina — Ley 25.326** (y su modernización en curso): datos sensibles, registro/medidas de seguridad, derechos ARCO; tener en cuenta el proyecto/actualización alineada a estándares GDPR.
- **Brasil — LGPD**, **California — CCPA/CPRA**, y otros estados de EE.UU.: derechos del consumidor, divulgación, opt-out.
- Buenas prácticas transversales: minimización (el E2EE ya limita lo que el operador ve), retención mínima, cifrado en tránsito y reposo, registro de consentimientos, y **acuerdos de tratamiento (DPA)** con cada encargado: hosting, KMS, proveedor KYC, email/SMTP.

## 3. Contenido íntimo y abuso

- **Difusión no consentida (NCII):** existe legislación creciente (EE.UU. estatal y federal, UK Online Safety Act con delitos de imagen íntima, movimientos tipo "Ley Olimpia" en LATAM). El **borrado unilateral** del producto es un punto a favor para la víctima; documentarlo como característica de seguridad. Prever además un canal de **denuncia/abuso** y respuesta.
- **CSAM (material de abuso infantil): tolerancia cero y obligaciones legales.** La verificación de edad 18+ es la primera barrera. En EE.UU., obligación de reporte a **NCMEC** ante conocimiento. Importante: el **E2EE impide escanear contenido**, así que la estrategia de prevención se apoya en verificación de edad estricta, controles a nivel de cuenta, denuncia y baneo, y cooperación legal — no en moderación del contenido cifrado. Conviene asesoría específica sobre el balance E2EE vs. obligaciones de detección por jurisdicción.
- **Consentimiento entre integrantes:** cada persona acepta cada foto antes de verla, sin esperar al resto (desde la 0.25.0; antes hacía falta que aceptaran todos). El servidor guarda quién la aceptó. Eso protege a quien recibe. El consentimiento de quien aparece en la foto lo exigen los términos de uso, y cualquiera puede borrarla para todos.

## 4. Políticas de tiendas de apps

- **Apple App Store:** las guías restringen contenido pornográfico/explícito (1.1.4) y exigen controles para UGC (filtros, denuncia, bloqueo, contacto). Riesgo real de rechazo; posible clasificación 17+/18+, y a veces empujan a distribución fuera de la store. Revisar las guidelines vigentes antes de enviar.
- **Google Play:** no admite apps cuyo fin principal sea el contenido sexual de sus usuarios. En una app de contenido de usuarios acepta que aparezca de forma incidental, si la app da acceso sobre todo a contenido no sexual, no lo promueve, lo oculta por defecto tras un filtro, impide el acceso a menores y contesta con exactitud el cuestionario de clasificación ([norma](https://support.google.com/googleplay/android-developer/answer/9876937)). Con E2EE la app no puede saber qué fotos ocultar, así que desde la 0.24.0 las tapa todas: ver una pide dos acciones y verlas todas, confirmar. Bóveda se presenta como lo que es, un sitio para fotos privadas de cualquier tipo.
- Acción: diseñar el flujo de **denuncia, bloqueo y baneo** y la clasificación por edad desde el principio; tener un plan B de distribución (web app / sideload) por si las stores rechazan.

## 5. Documentos y consentimientos a preparar

- **Términos de servicio** (incluyendo prohibición de menores, de NCII y de CSAM; consecuencias; jurisdicción y ley aplicable).
- **Política de privacidad** (qué se recoge, base legal, encargados, transferencias, retención, derechos, contacto del responsable/DPO).
- **Consentimiento explícito** para el tratamiento de datos sensibles en el onboarding.
- **Aviso honesto de límites técnicos:** ninguna app puede impedir al 100% que alguien fotografíe la pantalla con otra cámara (iOS solo detecta capturas; Android usa FLAG_SECURE pero no es infalible). Comunicarlo con claridad evita responsabilidad por expectativas falsas.

## Checklist pre-lanzamiento

- [ ] Asesoría legal local confirmada para cada mercado objetivo.
- [ ] Proveedor KYC integrado con gating en backend (no solo cliente).
- [ ] DPIA realizada (si hay usuarios UE/UK) y base legal documentada (consentimiento explícito).
- [ ] DPA firmados con hosting, KMS, KYC y email.
- [x] Política de privacidad y términos publicados. La app 0.23.0 pide aceptar los términos.
- [ ] Consentimiento explícito con una casilla propia para datos sensibles (hoy la política lo apoya en elegir y subir la foto).
- [x] Denuncia, bloqueo y suspensión de cuentas (0.23.0, ver `docs/MODERACION.md`).
- [ ] Proceso de respuesta ante CSAM/NCII y, donde aplique, reporte a la autoridad correspondiente.
- [ ] Clasificación por edad y cumplimiento de políticas de Apple/Google (o plan de distribución alternativo).
- [x] Aviso honesto sobre límites de captura de pantalla (política y términos).
- [ ] Plan de retención/borrado y de respuesta a brechas (incluida notificación en plazo).

## Cómo ayuda el diseño actual

- **E2EE:** el operador no ve el contenido → menos exposición y mejor postura de minimización (pero ojo con el hallazgo H1 en `docs/SECURITY-REVIEW.md` y el [ADR-002](ADR-002-e2ee-puro.md)).
- **Crypto-shredding:** el borrado es real e irreversible, alineado con el derecho de supresión y con la protección a la víctima de NCII.
- **Aceptar cada foto antes de verla:** nadie recibe una foto sin haberla pedido.
- **Edad:** hoy es la fecha de nacimiento que declara cada persona. Los datos y el flujo permiten añadir KYC.
