import React, { useCallback, useEffect, useState } from 'react';
import { AppState, Button, Linking, Text, View } from 'react-native';
import { ensureCallPermissions, hasCallPermissions } from '../permissions';
import { NOTICES } from '../state/callReducer';
import { common } from '../screens/styles';

type Denied = 'denied' | 'blocked';
type Props = { result: Denied; onRetry(): void; onGranted(): void };

/** Shown instead of starting/accepting a call when camera or mic is missing. */
export function PermissionNotice({ result, onRetry, onGranted }: Props) {
  // The user may grant it in Settings and come back: re-check whenever the app returns to the foreground.
  useEffect(() => {
    const sub = AppState.addEventListener('change', async next => {
      if (next === 'active' && (await hasCallPermissions())) onGranted();
    });
    return () => sub.remove();
  }, [onGranted]);

  return (
    <View style={common.gap}>
      <Text style={common.notice}>{NOTICES.permission}</Text>
      {result === 'blocked' ? (
        <Button title="Open settings" onPress={() => Linking.openSettings()} />
      ) : (
        <Button title="Try again" onPress={onRetry} />
      )}
    </View>
  );
}

/** Runs an action only once camera + mic are granted; otherwise exposes why, for <PermissionNotice>. */
export function usePermissionGate() {
  const [denied, setDenied] = useState<Denied | null>(null);
  const run = useCallback(async (action: () => void) => {
    const result = await ensureCallPermissions();
    if (result === 'granted') {
      setDenied(null);
      action();
    } else {
      setDenied(result);
    }
  }, []);
  const clear = useCallback(() => setDenied(null), []);
  return { denied, run, clear };
}
