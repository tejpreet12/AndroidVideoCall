import React, { useEffect } from 'react';
import { BackHandler, Button, Text, View } from 'react-native';
import NativeLocalCall from '../../specs/NativeLocalCall';
import { STATUS_LABEL, useCallStore } from '../state/callStore';
import { common } from './styles';

type Props = { onLeave(): void };

// Errors also arrive as events (notice), so a rejected promise needs no extra handling here.
const start = () => NativeLocalCall.startLocalServer().catch(() => undefined);

export function HostScreen({ onLeave }: Props) {
  const state = useCallStore();
  useEffect(() => {
    start();
  }, []);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      onLeave();
      return true;
    });
    return () => sub.remove();
  }, [onLeave]);

  const running = state.connection !== 'stopped' && state.connection !== 'failed';

  return (
    <View style={common.screen}>
      <Text style={common.title}>Host</Text>
      {state.roomId && (
        <View>
          <Text style={common.label}>Room ID</Text>
          <Text style={common.roomId}>{state.roomId}</Text>
        </View>
      )}
      {state.address && (
        <View>
          <Text style={common.label}>Address (IP:port)</Text>
          <Text style={common.value}>{state.address}</Text>
        </View>
      )}
      <Text style={common.status}>{STATUS_LABEL[state.connection]}</Text>
      {state.notice && <Text style={common.notice}>{state.notice}</Text>}
      <View style={common.spacer} />
      {running ? (
        <Button title="Stop server" onPress={() => NativeLocalCall.stopLocalServer()} />
      ) : (
        <Button title="Start server" onPress={start} />
      )}
      <Button title="Leave" color="#757575" onPress={onLeave} />
    </View>
  );
}
