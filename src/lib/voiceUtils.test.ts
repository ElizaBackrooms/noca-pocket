import test from 'node:test';
import assert from 'node:assert/strict';
import {
  combineTranscript,
  formatCallDuration,
  formatSpeechText,
  getSpeechRecognitionCtor,
  isHangUpPhrase,
  mapSpeechErrorToMessage,
  mergeLiveTranscript,
  pickPreferredVoice,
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

test('pickPreferredVoice selects natural language-matched voices over robotic fallbacks', () => {
  const voices = [
    { name: 'eSpeak Robot', lang: 'en-US', localService: true, default: true },
    { name: 'Google US English Natural', lang: 'en-US', localService: true, default: false },
    { name: 'French Natural', lang: 'fr-FR', localService: true, default: false },
  ];
  assert.equal(pickPreferredVoice(voices, 'en-US')?.name, 'Google US English Natural');
  assert.equal(pickPreferredVoice(voices, 'fr-FR')?.name, 'French Natural');
  assert.equal(pickPreferredVoice([], 'en-US'), null);
});

test('mergeLiveTranscript smoothly combines committed and interim speech chunks', () => {
  assert.equal(mergeLiveTranscript('open youtube', 'and search lofi'), 'open youtube and search lofi');
  assert.equal(mergeLiveTranscript('', 'turn on battery saver'), 'turn on battery saver');
  assert.equal(mergeLiveTranscript('go home', ''), 'go home');
});

test('isHangUpPhrase detects natural hang-up commands without false positives', () => {
  assert.equal(isHangUpPhrase('hang up'), true);
  assert.equal(isHangUpPhrase('End call please'), true);
  assert.equal(isHangUpPhrase('Okay goodbye!'), true);
  assert.equal(isHangUpPhrase("that's all"), true);
  assert.equal(isHangUpPhrase('open google chrome app'), false);
  assert.equal(isHangUpPhrase(''), false);
});

test('formatCallDuration formats live call timer cleanly as mm:ss', () => {
  assert.equal(formatCallDuration(0), '00:00');
  assert.equal(formatCallDuration(9), '00:09');
  assert.equal(formatCallDuration(65), '01:05');
  assert.equal(formatCallDuration(605), '10:05');
  assert.equal(formatCallDuration(-4), '00:00');
});


