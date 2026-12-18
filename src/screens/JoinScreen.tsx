import React, { useEffect, useState } from 'react';
import { BackHandler, Button, FlatList, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import NativeLocalCall from '../../specs/NativeLocalCall';
import { PermissionNotice, usePermissionGate } from '../components/PermissionNotice';
import { STATUS_LABEL, useCallStore } from '../state/callStore';
import { common } from './styles';

type Props = { onLeave(): void };

const DEFAULT_PORT = 8888;

/** "1.2.3.4" or "1.2.3.4:5678". Bad input is passed through; native answers with `invalid_address`. */
function parseAddress(text: string): [string, number] {
  const [ip, port] = text.trim().split(':');
  return [ip ?? '', port ? Number(port) : DEFAULT_PORT];
}

export function JoinScreen({ onLeave }: Props) {
  const state = useCallStore();
  const [typed, setTyped] = useState('');
  const { denied, run, clear } = usePermissionGate();
  const startCall = () => run(() => NativeLocalCall.startVideoCall());

  useEffect(() => {
    NativeLocalCall.startDiscovery();
    return () => NativeLocalCall.stopDiscovery();
  }, []);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      onLeave();
      return true;
    });
    return () => sub.remove();
  }, [onLeave]);

  const joined = state.connection === 'connected' || state.connection === 'reconnecting';
  const busy = state.connection === 'connecting';
  const status = state.connection === 'stopped' ? STATUS_LABEL.failed : STATUS_LABEL[state.connection];

  return (
    <View style={common.screen}>
      <Text style={common.title}>Join</Text>
      <Text style={common.status}>{status}</Text>
      {state.notice && <Text style={common.notice}>{state.notice}</Text>}

      {joined ? (
        <>
          <View>
            <Text style={common.label}>Room ID</Text>
            <Text style={common.roomId}>{state.roomId}</Text>
            <Text style={common.value}>{state.address}</Text>
          </View>
          {denied && <PermissionNotice result={denied} onRetry={startCall} onGranted={clear} />}
          <View style={common.spacer} />
          {state.call === 'calling' ? (
            <>
              <Text style={common.status}>Calling…</Text>
              <Button title="Cancel" color="#d32f2f" onPress={() => NativeLocalCall.endCall()} />
            </>
          ) : (
            <Button title="Call" disabled={state.connection !== 'connected'} onPress={startCall} />
          )}
          <Button title="Disconnect" color="#757575" onPress={() => NativeLocalCall.disconnect()} />
        </>
      ) : (
        <>
          <Text style={common.label}>Hosts on this network</Text>
          <FlatList
            style={styles.list}
            data={state.hosts}
            keyExtractor={h => h.name}
            ListEmptyComponent={<Text style={common.label}>Searching… (or enter the IP below)</Text>}
            renderItem={({ item }) => (
              <Pressable
                style={styles.host}
                disabled={busy}
                onPress={() => NativeLocalCall.connectToHost(item.host, item.port)}>
                <Text style={common.value}>{item.name}</Text>
                <Text style={common.label}>
                  {item.host}:{item.port}
                </Text>
              </Pressable>
            )}
          />
          <Text style={common.label}>Host IP (port optional, default {DEFAULT_PORT})</Text>
          <View style={common.row}>
            <TextInput
              style={styles.input}
              value={typed}
              onChangeText={setTyped}
              placeholder="192.168.1.23"
              placeholderTextColor="#9e9e9e"
              autoCapitalize="none"
              autoCorrect={false}
              keyboardType="url"
            />
            <Button
              title="Connect"
              disabled={busy}
              onPress={() => NativeLocalCall.connectToHost(...parseAddress(typed))}
            />
          </View>
        </>
      )}
      <Button title="Leave" color="#757575" onPress={onLeave} />
    </View>
  );
}

const styles = StyleSheet.create({
  list: { flexGrow: 0, maxHeight: 260 },
  host: { paddingVertical: 12, borderBottomWidth: StyleSheet.hairlineWidth, borderColor: '#ccc' },
  // Explicit colours: in system dark mode the default text colour is white, invisible on this white screen.
  input: {
    flex: 1,
    borderWidth: 1,
    borderColor: '#bbb',
    borderRadius: 8,
    paddingHorizontal: 12,
    height: 44,
    fontSize: 16,
    color: '#111',
    backgroundColor: '#fff',
  },
});
