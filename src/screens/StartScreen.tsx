import React, { useState } from 'react';
import { Button, Linking, Text, View } from 'react-native';
import { ensureLocalNetworkPermission, type PermissionResult } from '../permissions';
import { NOTICES } from '../state/callReducer';
import { common } from './styles';

type Props = { onHost(): void; onJoin(): void };

export function StartScreen({ onHost, onJoin }: Props) {
  const [denied, setDenied] = useState<Exclude<PermissionResult, 'granted'> | null>(null);

  // Android 17+ blocks every LAN socket until the user allows local network access.
  const withLocalNetwork = (go: () => void) => async () => {
    const result = await ensureLocalNetworkPermission();
    if (result === 'granted') {
      setDenied(null);
      go();
    } else {
      setDenied(result);
    }
  };

  return (
    <View style={common.screen}>
      <Text style={common.title}>Local Video Call</Text>
      <Text style={common.label}>Both phones must be on the same Wi-Fi, or one phone's hotspot.</Text>
      <Button title="Host a call" onPress={withLocalNetwork(onHost)} />
      <Button title="Join a call" onPress={withLocalNetwork(onJoin)} />
      {denied && (
        <>
          <Text style={common.notice}>{NOTICES.local_network}</Text>
          {denied === 'blocked' ? (
            <Button title="Open settings" onPress={() => Linking.openSettings()} />
          ) : (
            <Text style={common.label}>Tap Host or Join again to allow it.</Text>
          )}
        </>
      )}
    </View>
  );
}
