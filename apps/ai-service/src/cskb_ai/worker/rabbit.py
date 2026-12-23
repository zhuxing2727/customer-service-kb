import aio_pika
from pamqp.commands import Basic

from cskb_ai.core.errors import ServiceError
from cskb_ai.ingestion.artifacts import encoded


class RabbitResultPublisher:
    def __init__(self, exchange):
        self.exchange = exchange

    async def publish_confirmed(self, envelope):
        message = aio_pika.Message(body=encoded(envelope), content_type="application/json",
            delivery_mode=aio_pika.DeliveryMode.PERSISTENT, message_id=envelope["eventId"],
            correlation_id=envelope["correlationId"], type=envelope["eventType"],
            headers={"traceparent": envelope["traceparent"]})
        confirmation = await self.exchange.publish(message, routing_key=envelope["eventType"], mandatory=True, timeout=10)
        if not isinstance(confirmation, Basic.Ack):
            raise ServiceError("RESULT_PUBLISH_NOT_CONFIRMED", 503, True)


async def consume(runtime, settings, worker_id, stop):
    from cskb_ai.worker.pipeline import IngestionWorker
    connection = await aio_pika.connect_robust(settings.rabbitmq_url, timeout=5)
    async with connection:
        channel = await connection.channel(publisher_confirms=True, on_return_raises=True)
        await channel.set_qos(prefetch_count=1)
        # Topology is owned by infra; passive lookup fails visibly on missing/mismatched setup.
        queue = await channel.get_queue("kb.ingest.q", ensure=True)
        exchange = await channel.get_exchange("kb.events", ensure=True)
        worker = IngestionWorker(runtime, RabbitResultPublisher(exchange), worker_id)
        async with queue.iterator() as iterator:
            while not stop.is_set():
                import asyncio
                pending = asyncio.create_task(anext(iterator))
                stopping = asyncio.create_task(stop.wait())
                done, _ = await asyncio.wait((pending, stopping), return_when=asyncio.FIRST_COMPLETED)
                if stopping in done:
                    pending.cancel()
                    await asyncio.gather(pending, return_exceptions=True)
                    break
                stopping.cancel()
                await asyncio.gather(stopping, return_exceptions=True)
                # Transport/confirm failure exits and closes channel with the original delivery unacked.
                await worker.handle(await pending)
