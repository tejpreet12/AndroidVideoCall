import React, { useEffect } from 'react';
import { BackHandler, Pressable, StyleSheet, Text, View } from 'react-native';
import { PermissionNotice, usePermissionGate } from '../components/PermissionNotice';

type Props = { onAccept(): void; onReject(): void };

export function IncomingCallScreen({ onAccept, onReject }: Props) {
  const { denied, run, clear } = usePermissionGate();

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      onReject();
      return true;
    });
    return () => sub.remove();
  }, [onReject]);

  return (
    <View style={styles.screen}>
      <Text style={styles.label}>Incoming video call</Text>
      <Text style={styles.title}>Client wants to call</Text>
      {denied && <PermissionNotice result={denied} onRetry={() => run(onAccept)} onGranted={clear} />}
      <View style={styles.buttons}>
        <Pressable style={[styles.round, styles.reject]} onPress={onReject} accessibilityLabel="Reject call">
          <Text style={styles.roundText}>Reject</Text>
        </Pressable>
        <Pressable style={[styles.round, styles.accept]} onPress={() => run(onAccept)} accessibilityLabel="Accept call">
          <Text style={styles.roundText}>Accept</Text>
        </Pressable>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#102027', padding: 24, justifyContent: 'space-between' },
  label: { color: '#b0bec5', fontSize: 16, marginTop: 48, textAlign: 'center' },
  title: { color: '#fff', fontSize: 30, fontWeight: '700', textAlign: 'center' },
  buttons: { flexDirection: 'row', justifyContent: 'space-around', marginBottom: 48 },
  round: { width: 96, height: 96, borderRadius: 48, alignItems: 'center', justifyContent: 'center' },
  reject: { backgroundColor: '#d32f2f' },
  accept: { backgroundColor: '#2e7d32' },
  roundText: { color: '#fff', fontSize: 16, fontWeight: '700' },
});
