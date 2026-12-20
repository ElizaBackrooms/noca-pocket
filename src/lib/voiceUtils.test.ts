import test from 'node:test';
import assert from 'node:assert/strict';
import {
  combineTranscript,
  formatSpeechText,
  getSpeechRecognitionCtor,
  mapSpeechErrorToMessage,
  type SpeechRecognitionConstructor,
} from './voiceUtils';

test('formatSpeechText simplifies paths, markdown, and code blocks for natural speech', () => {
  const input = 'Saved `report` to /sdcard/Documents/battery-report.txt with **Battery Saver** ON.';
  const result = formatSpeechText(input);
  assert.equal(result, 'Saved report to file battery-report.txt with Battery Saver ON.');

  const withCode = 'Done.\n```bash\necho hi\n```\nAll set.';
  assert.equal(formatSpeechText(withCode), 'Done. code block omitted. All set.');
});

test('formatSpeechText truncates long text cleanly on a sentence boundary', () => {
  const long = `${'Sentence one is here. '.repeat(25)}Final trailing note.`;
  const result = formatSpeechText(long, 120);
  assert.ok(result.length <= 120);
  assert.ok(result.endsWith('.'));
});

test('combineTranscript merges spoken text cleanly with existing prompt', () => {
  assert.equal(combineTranscript('', 'enable battery saver'), 'enable battery saver');
  assert.equal(combineTranscript('Open Settings', 'and dim screen'), 'Open Settings and dim screen');
  assert.equal(combineTranscript('Open Settings', '   '), 'Open Settings');
});

test('mapSpeechErrorToMessage returns helpful messages and ignores aborted', () => {
  assert.ok(mapSpeechErrorToMessage('not-allowed').toLowerCase().includes('microphone permission'));
  assert.ok(mapSpeechErrorToMessage('network').toLowerCase().includes('offline voice'));
  assert.equal(mapSpeechErrorToMessage('aborted'), '');
});

test('getSpeechRecognitionCtor detects standard or webkit prefixed constructor', () => {
  const FakeCtor = function FakeSpeech() {} as unknown as SpeechRecognitionConstructor;
  assert.equal(getSpeechRecognitionCtor(undefined), null);
  assert.equal(getSpeechRecognitionCtor({}), null);
  assert.equal(getSpeechRecognitionCtor({ webkitSpeechRecognition: FakeCtor }), FakeCtor);
  assert.equal(getSpeechRecognitionCtor({ SpeechRecognition: FakeCtor }), FakeCtor);
});
