import React, { useCallback, useState } from 'react';
import { StatusBar, StyleSheet } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import NativeLocalCall from './specs/NativeLocalCall';
import { CallScreen } from './src/screens/CallScreen';
import { HostScreen } from './src/screens/HostScreen';
import { IncomingCallScreen } from './src/screens/IncomingCallScreen';
import { JoinScreen } from './src/screens/JoinScreen';
import { StartScreen } from './src/screens/StartScreen';
import { useLocalCall } from './src/state/useLocalCall';

type Mode = 'start' | 'host' | 'join';

function App() {
  const { state, dispatch } = useLocalCall();
  const [mode, setMode] = useState<Mode>('start');

  const leave = useCallback(() => {
    if (mode === 'host') NativeLocalCall.stopLocalServer();
    if (mode === 'join') NativeLocalCall.disconnect();
    dispatch({ type: 'reset' });
    setMode('start');
  }, [mode, dispatch]);

  const inCall = state.call === 'connecting' || state.call === 'active';
  const ringing = mode === 'host' && state.call === 'ringing';

  return (
    <SafeAreaProvider>
      <StatusBar barStyle="dark-content" />
      <SafeAreaView style={styles.root}>
        {inCall ? (
          <CallScreen state={state} />
        ) : ringing ? (
          <IncomingCallScreen onAccept={() => NativeLocalCall.acceptCall()} onReject={() => NativeLocalCall.rejectCall()} />
        ) : mode === 'host' ? (
          <HostScreen state={state} onLeave={leave} />
        ) : mode === 'join' ? (
          <JoinScreen state={state} onLeave={leave} />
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
