# Pedidos360 · Backend

Repositorio del backend para EC2. Contiene los microservicios Spring Boot, PostgreSQL, RabbitMQ en clúster de tres nodos, Kafka de tres brokers con un ensemble ZooKeeper de tres nodos, Kafka UI y Nginx como proxy de API. Todo se inicia con **un único** `docker-compose.yml`.

```text
Frontend Angular local :4200
  → HTTPS API Gateway (JWT Entra ID)
  → HTTP EC2 :80 / Nginx (solo /api/*)
  → microservicios Spring Boot
  → PostgreSQL, Kafka/ZooKeeper y RabbitMQ en la red privada de Docker
```

Este repositorio no contiene el frontend. La raíz de Nginx no sirve una página; API Gateway se utiliza para las rutas de API.

## Contenido

- `docker-compose.yml`: infraestructura y servicios de aplicación en un solo Compose.
- `Dockerfile`, `pom.xml`, `common/` y los cinco módulos Spring Boot: catálogo, pedidos, auditoría, reportes y administración de mensajería.
- `nginx/`: proxy HTTP que entrega las rutas `/api/...` a cada microservicio.
- `.env.example`: plantilla de configuración sin credenciales privadas.

## Preparar y levantar

En una máquina con Docker Compose v2 (Java y Maven solo son necesarios para ejecutar fuera de Docker):

```bash
cp .env.example .env
```

Edita `.env`: establece una contraseña de base de datos y confirma que el issuer/audience de Entra sean los de tu registro. Para RabbitMQ la demo usa `admin/admin`, como está configurado en el ejemplo. Si vas a reutilizar los volúmenes del despliegue anterior, conserva los valores anteriores de `DB_PASSWORD`, `RABBITMQ_ERLANG_COOKIE`, `RABBITMQ_USER` y `RABBITMQ_PASSWORD`; cambiar esas variables no cambia las credenciales ya almacenadas en los volúmenes.

```bash
docker compose up -d --build
docker compose ps
```

PostgreSQL y RabbitMQ/Kafka conservan los datos en volúmenes con nombre. `docker compose down` detiene y retira contenedores; no agregues `-v` si quieres conservar esos datos.

La pila completa consume memoria: una EC2 t3.micro tiene cerca de 1 GiB de RAM; los 8 GiB mencionados corresponden al disco. Con todos los brokers y microservicios ejecutándose, esa memoria puede agotarse. Si aparecen contenedores `OOMKilled` o reinicios, revisa `docker stats` y la memoria disponible antes de repetir el despliegue.

## API Gateway y frontend

En API Gateway configura una única integración HTTP al Nginx de esta instancia:

```text
http://<IPv4 pública actual de EC2>:80
```

Asigna `ANY /api/{proxy+}` a esa integración y aplica el JWT authorizer de Microsoft Entra:

- Identity source: `$request.header.Authorization`
- Issuer: `https://login.microsoftonline.com/1a1fed8a-8960-4a10-95a1-f9d77a98832a/v2.0`
- Audience: `d0b2e05c-58b9-4d02-aade-281d22bb3074`
- Authorization scope: `access_as_user`

Configura CORS en la HTTP API para el origen `http://localhost:4200`, métodos `GET, POST, PUT, PATCH, DELETE, OPTIONS` y headers `Authorization, Content-Type, Accept`. En el Security Group permite TCP 80 para que Gateway alcance Nginx. La IP pública puede cambiar: al cambiar, actualiza el destino de esta misma integración; el frontend conserva su URL local y el Invoke URL de la API.

En Entra registra `http://localhost:4200/redirect` como Redirect URI de tipo SPA. El navegador abre el frontend en `http://localhost:4200`; no abras el Invoke URL como si fuera la página de Pedidos360.

## Flujos RabbitMQ

| Flujo | Productor | Exchange (tipo) → routing key | Cola (quorum) | Consumidor | DLQ |
| --- | --- | --- | --- | --- | --- |
| Pedidos | `orders-service` (outbox) | `pedidos360.events` (direct) → `pedido.event` | `pedidos360.audit.queue` | `audit-service` | `pedidos360.audit.dlq` |
| Catálogo | `catalog-service` (tras el commit) | `pedidos360.catalog` (topic) → `producto.creado` / `producto.actualizado` / `producto.eliminado` | `pedidos360.catalog.audit.queue` (binding `producto.*`) | `audit-service` | `pedidos360.catalog.dlq` |
| Notificaciones | `orders-service` (outbox) | `pedidos360.events` (direct) → `pedido.event` | `pedidos360.notificaciones.queue` | `report-service` | `pedidos360.notificaciones.dlq` |

Las tres colas usan el dead-letter exchange `pedidos360.dlx`. Si un consumidor falla 4 veces, el mensaje se rechaza sin reencolar y RabbitMQ lo mueve a la DLQ correspondiente, donde un listener lo registra con `log.error` (`audit-service` para auditoría y catálogo, `report-service` para notificaciones). La topología se declara en `common/.../config/RabbitTopologyConfiguration.java`; los cambios de catálogo se consultan en `GET /api/audit/catalog-events` (rol `Admin`).

## Scripts de carga

En `scripts/` hay dos generadores de mensajes de prueba. Solo necesitan Python 3 (viene en Ubuntu) y se ejecutan **en la EC2, desde la carpeta de este repositorio**. Todos aceptan `--simular` para ver los mensajes sin enviarlos y `--help` para ver las opciones.

**RabbitMQ** (`rabbit_publicar.py`): publica por la API de RabbitMQ Management (puerto `15672`, usuario `admin/admin` por defecto).

```bash
python3 scripts/rabbit_publicar.py --flujo pedidos --cantidad 100
python3 scripts/rabbit_publicar.py --flujo catalogo --cantidad 20 --invalidos 3
```

`--invalidos N` agrega mensajes malformados: el consumidor los rechaza y RabbitMQ los mueve a la DLQ (`pedidos360.audit.dlq` y `pedidos360.notificaciones.dlq` en el flujo de pedidos, `pedidos360.catalog.dlq` en el de catálogo). Se ven con `docker compose logs audit-service report-service | grep -i dlq | tail`.

**Kafka** (`kafka_carga.py`): publica 5000 eventos en `pedidos.eventos` con `kafka-console-producer` dentro del contenedor del broker. Cada pedido genera `PEDIDO_CREADO` y, en parte de ellos, `PEDIDO_ENTREGADO` o `PEDIDO_CANCELADO`; la clave es el `pedidoId`.

```bash
python3 scripts/kafka_carga.py
python3 scripts/kafka_carga.py --eventos 1000 --invalidos 5
```

Mientras corre, en Kafka UI → *Consumers* se ve el *consumer lag* de `audit-group` y `report-group` subir y volver a 0. Los eventos usan el cliente `carga-prueba`, así que también aparecen en los reportes.

## Roles y permisos

Los roles son *App roles* del registro de aplicación en Microsoft Entra ID. Llegan en el claim `roles` del JWT y Spring Security los convierte en `ROLE_Admin` y `ROLE_Trabajador` (`common/.../config/Roles.java`). Un usuario sin rol asignado es **Cliente**.

| Acción | Cliente | Trabajador | Admin |
| --- | :---: | :---: | :---: |
| Ver catálogo (`GET /api/products`) | ✅ | ✅ | ✅ |
| Crear, editar o eliminar productos | ❌ | ✅ | ✅ |
| Crear pedidos | ✅ (a su nombre) | ✅ | ✅ |
| Ver pedidos | Solo los suyos | Todos | Todos |
| Cambiar estado de pedidos | Solo cancelar los suyos en `CREADO` | ✅ | ✅ |
| Auditoría y reportes (`/api/audit`, `/api/reports`) | ❌ | ❌ | ✅ |
| Administración RabbitMQ y Kafka (`/api/admin`) | ❌ | ❌ | ✅ |

Las reglas por ruta están en `ApiSecurityConfiguration`; las reglas por dueño del pedido, en `OrdersController`. Un acceso denegado responde `403`.

## Pruebas

Las pruebas no necesitan Docker, Kafka, RabbitMQ ni PostgreSQL: los repositorios, `AmqpAdmin`, `AdminClient` y `KafkaTemplate` se reemplazan por mocks y el JWT de Entra ID se simula con `spring-security-test`.

```bash
mvn -B test
```

| Módulo | Qué se prueba |
| --- | --- |
| `common` | Validación de eventos (`PedidoEventValidator`) y validadores JWT de audiencia y scope `access_as_user`. |
| `catalog-service` | Productor RabbitMQ (exchange, routing key y confirmación), CRUD de productos, 401 sin token, 403 sin scope o sin rol `Trabajador`/`Admin`, 400 con datos inválidos y 404 si no existe. |
| `orders-service` | Cálculo del total, evento `PEDIDO_CREADO` en la outbox, transiciones de estado y permisos por rol (el cliente solo ve y cancela sus pedidos). |
| `audit-service` | Consumidores Kafka y RabbitMQ (pedidos y catálogo): guardan la auditoría, omiten duplicados y rechazan mensajes inválidos para que terminen en la DLQ/DLT. |
| `report-service` | Cálculo de KPIs (ventas, entregados, lead time). |
| `messaging-admin-service` | Crear/eliminar colas, exchanges y bindings; eliminar tópicos, validar nombres, no reducir particiones y exigir rol `Admin`. |

El `Dockerfile` compila con `-DskipTests` para que la imagen se construya rápido en EC2; las pruebas se ejecutan antes de subir cambios.

## Acceso a herramientas de prueba

Los puertos publicados por Compose son:

- `80`: Nginx y rutas de API para API Gateway.
- `8080`: Kafka UI.
- `15672`: RabbitMQ Management; usuario/clave inicial del ejemplo: `admin/admin`.
- `5672`: protocolo AMQP de RabbitMQ.
- `9092`, `9093`, `9094`: listeners host de los tres brokers Kafka.
- `2181`, `2182`, `2183`: cliente de `zookeeper-1`, `zookeeper-2` y `zookeeper-3`, enlazados solo a `127.0.0.1` (usar túnel SSH).
- `3000`: health check de Nginx, enlazado solo a `127.0.0.1`.

No se publica el puerto `5432`; PostgreSQL queda en la red Docker. Para acceder desde Internet a una herramienta de prueba, además de publicar el puerto, su Security Group debe permitirlo.

## Detener los Compose anteriores antes de migrar

El proyecto anterior ejecutaba la infraestructura y la aplicación desde dos Compose. Antes de iniciar este archivo en la misma EC2, detén los dos grupos viejos para liberar sus puertos. `stop` no borra los contenedores ni los volúmenes:

```bash
cd /home/ubuntu/Pedidos360/backend
docker compose stop
cd /home/ubuntu/Pedidos360
docker compose stop
```

Antes de detener la copia antigua, conserva su `backend/.env`. En la nueva carpeta de backend, úsalo si aún no existe `.env`; si nunca hubo uno, copia `.env.example` y configura sus valores. Después de copiar este repositorio a EC2, ejecuta `docker compose up -d --build` desde su raíz. Este Compose reutiliza los nombres de volúmenes actuales de PostgreSQL, Kafka y RabbitMQ para conservar los datos.

## Separación de repositorios

Esta carpeta es un repositorio independiente del frontend. Crea un repositorio GitHub vacío para el backend y, desde aquí, configura su remoto:

```bash
git remote add origin https://github.com/<usuario>/Pedidos360-Backend.git
git push -u origin main
```

No subas `.env`; está excluido por `.gitignore`.
