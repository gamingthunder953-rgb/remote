const KEY_VALUE_REGEX =
  /\b(token|secret|password|credential|privateKey|publicKey|signature|pairingCode|code|ice-pwd|ice-ufrag|a=fingerprint|bearer)\b(\s*[:=]\s*"?)([^"\s,}]+)("?)/gi;
const BASE64_LONG_REGEX = /[A-Za-z0-9+/=_-]{44,}/g;
const PAIRING_CODE_REGEX = /\b[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}\b/g;

export function redactSensitiveText(input: string): string {
  let out = input.replace(KEY_VALUE_REGEX, (_full, key, sep, _val, quote) => {
    return `${key}${sep}[REDACTED]${quote}`;
  });
  out = out.replace(PAIRING_CODE_REGEX, '[REDACTED_CODE]');
  out = out.replace(BASE64_LONG_REGEX, (match) => {
    if (match.startsWith('stun:') || match.startsWith('wss://')) return match;
    return `[REDACTED_B64:${match.length}]`;
  });
  return out;
}
