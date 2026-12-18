import React, { useEffect } from 'react';
import { BackHandler, Pressable, StyleSheet, Text, View } from 'react-native';
import NativeLocalCall from '../../specs/NativeLocalCall';
import RTCVideoView from '../../specs/RTCVideoViewNativeComponent';
import { STATUS_LABEL, type State } from '../state/callReducer';

type Props = { state: State };

function Control({ label, onPress, danger }: { label: string; onPress(): void; danger?: boolean }) {
  return (
    <Pressable style={[styles.control, danger && styles.end]} onPress={onPress} accessibilityLabel={label}>
      <Text style={styles.controlText}>{label}</Text>
    </Pressable>
  );
}

export function CallScreen({ state }: Props) {
  const { media } = state;

  // Back must not drop the call by accident; End is explicit.
  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => true);
    return () => sub.remove();
  }, []);

  const status =
    state.connection === 'reconnecting'
      ? STATUS_LABEL.reconnecting
      : state.call === 'connecting'
        ? 'Connecting…'
        : media.audioInterrupted
          ? 'Audio paused by another app'
          : null;

  return (
    <View style={styles.screen}>
      <RTCVideoView streamKind="remote" mirror={false} style={StyleSheet.absoluteFill} />
      {!media.remoteCameraEnabled && (
        <View style={[StyleSheet.absoluteFill, styles.remoteOff]}>
          <Text style={styles.remoteOffText}>Camera is turned off</Text>
        </View>
      )}
      {media.cameraEnabled ? (
        <RTCVideoView streamKind="local" mirror={media.frontCamera} style={styles.local} />
      ) : (
        <View style={[styles.local, styles.cameraOff]}>
          <Text style={styles.cameraOffText}>Camera off</Text>
        </View>
      )}
      {status && <Text style={styles.status}>{status}</Text>}
      <View style={styles.controls}>
        <Control label={media.micEnabled ? 'Mute' : 'Unmute'} onPress={() => NativeLocalCall.toggleMicrophone()} />
        <Control
          label={media.cameraEnabled ? 'Camera off' : 'Camera on'}
          onPress={() => NativeLocalCall.toggleCamera()}
        />
        <Control label="Flip" onPress={() => NativeLocalCall.switchCamera()} />
        <Control label="End" danger onPress={() => NativeLocalCall.endCall()} />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#000' },
  local: { position: 'absolute', top: 16, right: 16, width: 110, height: 150, borderRadius: 8, overflow: 'hidden' },
  cameraOff: { backgroundColor: '#263238', alignItems: 'center', justifyContent: 'center' },
  // Covers the remote video's frozen last frame while the other side's camera is off.
  remoteOff: { backgroundColor: '#1c262b', alignItems: 'center', justifyContent: 'center' },
  remoteOffText: { color: '#cfd8dc', fontSize: 18 },
  cameraOffText: { color: '#fff', fontSize: 13 },
  status: {
    position: 'absolute',
    top: 24,
    left: 16,
    right: 140,
    color: '#fff',
    backgroundColor: 'rgba(0,0,0,0.55)',
    padding: 8,
    borderRadius: 6,
    fontSize: 15,
  },
  controls: { position: 'absolute', bottom: 32, left: 0, right: 0, flexDirection: 'row', justifyContent: 'space-evenly' },
  control: {
    width: 72,
    height: 72,
    borderRadius: 36,
    backgroundColor: 'rgba(255,255,255,0.2)',
    alignItems: 'center',
    justifyContent: 'center',
  },
  end: { backgroundColor: '#d32f2f' },
  controlText: { color: '#fff', fontSize: 13, fontWeight: '600', textAlign: 'center' },
});
