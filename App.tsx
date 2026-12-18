import React, { useCallback, useState } from 'react';
import { StatusBar, StyleSheet } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import NativeLocalCall from './specs/NativeLocalCall';
import { CallScreen } from './src/screens/CallScreen';
import { HostScreen } from './src/screens/HostScreen';
import { IncomingCallScreen } from './src/screens/IncomingCallScreen';
import { JoinScreen } from './src/screens/JoinScreen';
import { StartScreen } from './src/screens/StartScreen';
import { useCallStore } from './src/state/callStore';
import { useNativeCallEvents } from './src/state/useNativeCallEvents';

type Mode = 'start' | 'host' | 'join';

function App() {
  useNativeCallEvents();
  const call = useCallStore(s => s.call);
  const reset = useCallStore(s => s.reset);
  const [mode, setMode] = useState<Mode>('start');

  const leave = useCallback(() => {
    if (mode === 'host') NativeLocalCall.stopLocalServer();
    if (mode === 'join') NativeLocalCall.disconnect();
    reset();
    setMode('start');
  }, [mode, reset]);

  const inCall = call === 'connecting' || call === 'active';
  const ringing = mode === 'host' && call === 'ringing';

  return (
    <SafeAreaProvider>
      <StatusBar barStyle="dark-content" />
      <SafeAreaView style={styles.root}>
        {inCall ? (
          <CallScreen />
        ) : ringing ? (
          <IncomingCallScreen onAccept={() => NativeLocalCall.acceptCall()} onReject={() => NativeLocalCall.rejectCall()} />
        ) : mode === 'host' ? (
          <HostScreen onLeave={leave} />
        ) : mode === 'join' ? (
          <JoinScreen onLeave={leave} />
        ) : (
          <StartScreen onHost={() => setMode('host')} onJoin={() => setMode('join')} />
        )}
      </SafeAreaView>
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#fff' },
});

export default App;
