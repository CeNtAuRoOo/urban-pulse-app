"""Regresiones sin red de la operación manual de cuarentena."""
from contextlib import redirect_stdout
import hashlib
from io import StringIO
from pathlib import Path
import unittest
from unittest.mock import Mock, call, ANY

import pika

from dlq import handle, QUEUE
from event_route import envelope


class RecoveryTest(unittest.TestCase):
    body = (Path(__file__).parents[2] / "docs/events/examples/report-created.json").read_bytes()
    target = ("019b0000-0000-7000-8000-000000000100", 1, hashlib.sha256(body).hexdigest())

    def setUp(self):
        self.channel = Mock()
        self.delivery = Mock(delivery_tag=13)
        self.head(self.body)
        self.output = StringIO()
        redirect = redirect_stdout(self.output)
        redirect.__enter__()
        self.addCleanup(redirect.__exit__, None, None, None)

    def head(self, body):
        self.channel.basic_get.return_value = (self.delivery, None, body)

    def test_inspect_returns_copy_and_no_free_text(self):
        handle(self.channel)
        self.channel.basic_nack.assert_called_once_with(13, requeue=True)
        self.channel.basic_publish.assert_not_called()
        self.assertIn(self.target[2], self.output.getvalue())
        self.assertNotIn("REPORT_CREATED", self.output.getvalue())

    def test_other_operator_or_conflicting_content_never_acknowledged(self):
        for other in (self.body.replace(b'000000000100', b'000000000105'),
                      self.body.replace(b'"schemaVersion": 1', b'"schemaVersion": 2'),
                      self.body + b' ', b'not-json'):
            self.head(other)
            with self.assertRaises(SystemExit):
                handle(self.channel, self.target)
        self.assertEqual(self.channel.basic_nack.call_count, 4)
        self.channel.basic_ack.assert_not_called()
        self.channel.basic_publish.assert_not_called()

    def test_no_message_is_not_successful_recovery(self):
        self.channel.basic_get.return_value = (None, None, None)
        with self.assertRaises(SystemExit):
            handle(self.channel, self.target)
        self.channel.basic_publish.assert_not_called()

    def test_delivery_is_acknowledged_only_after_mandatory_confirm(self):
        handle(self.channel, self.target)
        self.assertEqual(self.channel.method_calls, [
            call.basic_get(queue=QUEUE, auto_ack=False),
            call.confirm_delivery(),
            call.basic_publish(exchange="urbanpulse.audit", routing_key="audit.v1",
                               mandatory=True, body=self.body, properties=ANY),
            call.basic_ack(13),
        ])
        props = self.channel.basic_publish.call_args.kwargs["properties"]
        self.assertEqual((props.message_id, props.delivery_mode), (self.target[0], 2))

    def test_returns_nacks_and_uncertain_confirm_leave_original_for_channel_close(self):
        for ex in (pika.exceptions.UnroutableError([]), pika.exceptions.NackError([]),
                   pika.exceptions.StreamLostError("test")):
            self.channel.basic_publish.side_effect = ex
            with self.assertRaises(type(ex)):
                handle(self.channel, self.target)
            self.channel.basic_ack.assert_not_called()

    def test_rejects_ambiguous_envelopes(self):
        for body in (self.body.replace(b'"schemaVersion": 1', b'"schemaVersion": true'),
                     self.body.replace(b'"schemaVersion": 1', b'"schemaVersion": 2,"schemaVersion": 1'),
                     self.body.replace(b'-7000-', b'-4000-'), self.body + b' ' * 32768,
                     self.body.decode().encode("utf-16")):
            self.assertIsNone(envelope(body))


if __name__ == "__main__":
    unittest.main()
