import React, { useCallback, useState } from 'react';
import { StatusBar, StyleSheet } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import NativeLocalCall from './specs/NativeLocalCall';
import { HostScreen } from './src/screens/HostScreen';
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

  return (
    <SafeAreaProvider>
      <StatusBar barStyle="dark-content" />
      <SafeAreaView style={styles.root}>
        {mode === 'start' && <StartScreen onHost={() => setMode('host')} onJoin={() => setMode('join')} />}
        {mode === 'host' && <HostScreen state={state} onLeave={leave} />}
        {mode === 'join' && <JoinScreen state={state} onLeave={leave} />}
      </SafeAreaView>
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#fff' },
});

export default App;
