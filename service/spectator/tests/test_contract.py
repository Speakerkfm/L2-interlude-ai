"""L2: контракт SP-R2 — битые строки не роняют ленту, неизвестный kind деградирует."""

import json
import os

import pytest

from service.spectator.arena.events.contract import CONTRACT_VERSION, decision_to_event, validate_batch


def test_valid_line_to_event(fix):
	line = open(os.path.join(fix, 'LivingPopulation-decisions.jsonl'), encoding='utf-8').readline()
	event, reason = decision_to_event(json.loads(line), boot=123)
	assert event and reason is None
	assert event['v'] == CONTRACT_VERSION
	assert event['boot'] == 123
	assert event['subject'] > 0 and event['text']


@pytest.mark.parametrize('bad', [
	{}, {'t': 'x', 'id': 1, 'name': 'A', 'text': 'b'}, {'t': 1, 'id': 1, 'name': 'A'},
	{'t': 1, 'id': 1, 'name': 'A', 'text': 7},
])
def test_invalid_lines_rejected(bad):
	event, reason = decision_to_event(bad, boot=1)
	assert event is None and reason


def test_unknown_activity_degrades_to_world():
	row = {'t': 1, 'id': 5, 'name': 'A', 'text': 'b', 'activity': 'nonsense'}
	event, _ = decision_to_event(row, boot=1)
	assert event['kind'] == 'world'


def test_batch_counts(fix):
	lines = open(os.path.join(fix, 'LivingPopulation-decisions.jsonl'), encoding='utf-8').readlines()[:50]
	rows = [json.loads(l) for l in lines]
	rows.append({'t': 1, 'id': 1, 'name': 'x'})  # битая — в rejects
	events, rejects = validate_batch(rows, boot=7)
	assert len(events) == 50 and len(rejects) == 1
