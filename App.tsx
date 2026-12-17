// Temporary dev screen (Task 1): proves the TurboModule, its events and the native view are wired.
// Replaced by the real screens in Task 4.
import React, { useEffect, useState } from 'react';
import { Button, StyleSheet, Text, View } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import NativeLocalCall from './specs/NativeLocalCall';
import RTCVideoView from './specs/RTCVideoViewNativeComponent';

function App() {
  const [result, setResult] = useState('');
  const [event, setEvent] = useState('');

  useEffect(() => {
    const sub = NativeLocalCall.onConnectionState(e => setEvent(JSON.stringify(e)));
    return () => sub.remove();
  }, []);

  const start = async () => setResult(JSON.stringify(await NativeLocalCall.startLocalServer()));

  return (
    <SafeAreaProvider>
      <SafeAreaView style={styles.container}>
        <Button title="Start server (stub)" onPress={start} />
        <Text style={styles.text}>result: {result}</Text>
        <Text style={styles.text}>event: {event}</Text>
        <RTCVideoView streamKind="local" mirror style={styles.video} />
      </SafeAreaView>
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, padding: 24, gap: 12 },
  text: { fontSize: 16 },
  video: { width: 120, height: 160 },
});

export default App;
