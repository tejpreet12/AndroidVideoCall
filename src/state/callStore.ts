import { create } from 'zustand';
import type {
  CallStateEvent,
  ConnectionStateEvent,
  DiscoveredHost,
  ErrorEvent,
  HostsChangedEvent,
  MediaStateEvent,
} from '../../specs/NativeLocalCall';

export type ConnectionStatus = 'stopped' | 'waiting' | 'connecting' | 'connected' | 'reconnecting' | 'failed';
export type CallStatus = 'idle' | 'calling' | 'ringing' | 'connecting' | 'active';
export type Media = {
  micEnabled: boolean;
  cameraEnabled: boolean;
  frontCamera: boolean;
  audioInterrupted: boolean;
  remoteCameraEnabled: boolean;
};

/** Everything the screens render. Only the native events below change it. */
export type CallState = {
  connection: ConnectionStatus;
  roomId: string | null;
  address: string | null;
  call: CallStatus;
  hosts: DiscoveredHost[];
  media: Media;
  notice: string | null;
};

type CallActions = {
  onConnectionState(event: ConnectionStateEvent): void;
  onHostsChanged(event: HostsChangedEvent): void;
  onCallState(event: CallStateEvent): void;
  onMediaState(event: MediaStateEvent): void;
  onError(event: ErrorEvent): void;
  dismissNotice(): void;
  reset(): void;
};

export const NOTICES: Record<string, string> = {
  rejected: 'Call rejected',
  ended_remote: 'Call ended by the other device',
  connection_lost: 'Connection lost',
  busy: 'Host is already connected to another device',
  unreachable: "Couldn't reach the host. Check the IP and that both phones are on the same Wi-Fi.",
  no_network: 'Connect to Wi-Fi or turn on the hotspot first',
  invalid_address: 'Enter a valid IP address',
  permission: 'Camera and microphone access are needed for video calls',
  local_network: 'Allow local network access so the two phones can find and reach each other',
  error: 'Something went wrong with the call',
};

export const STATUS_LABEL: Record<ConnectionStatus, string> = {
  stopped: 'Not running',
  waiting: 'Waiting for a device to join…',
  connecting: 'Connecting…',
  connected: 'Connected',
  reconnecting: 'Connection lost, reconnecting…',
  failed: 'Not connected',
};

export const initialState: CallState = {
  connection: 'stopped',
  roomId: null,
  address: null,
  call: 'idle',
  hosts: [],
  media: { micEnabled: true, cameraEnabled: true, frontCamera: true, audioInterrupted: false, remoteCameraEnabled: true },
  notice: null,
};

// Native sends plain strings; values this app version doesn't know are ignored.
const isConnectionStatus = (value: string): value is ConnectionStatus => value in STATUS_LABEL;
const isCallStatus = (value: string): value is CallStatus =>
  ['idle', 'calling', 'ringing', 'connecting', 'active'].includes(value);
const noticeFor = (reason?: string) => (reason ? NOTICES[reason] ?? null : null);

/**
 * One global store for the call. Each native event has a matching action (wired up in useNativeCallEvents);
 * screens read what they need with `useCallStore()`.
 */
export const useCallStore = create<CallState & CallActions>()(set => ({
  ...initialState,

  onConnectionState: ({ state, roomId, address, reason }) => {
    if (!isConnectionStatus(state)) return;
    if (state === 'stopped') {
      set({ connection: state, roomId: null, address: null });
      return;
    }
    set(current => ({
      connection: state,
      roomId: roomId ?? current.roomId,
      address: address ?? current.address,
      // A failure explains itself; a successful (re)connect clears an old message.
      notice: state === 'failed' ? noticeFor(reason) : state === 'connected' ? null : current.notice,
    }));
  },

  onHostsChanged: ({ hosts }) => set({ hosts }),

  onCallState: ({ state, reason }) => {
    if (!isCallStatus(state)) return;
    if (state === 'idle') {
      set({ call: state, media: initialState.media, notice: noticeFor(reason) });
      return;
    }
    set({ call: state });
  },

  onMediaState: event =>
    set({
      media: {
        micEnabled: event.micEnabled,
        cameraEnabled: event.cameraEnabled,
        frontCamera: event.frontCamera,
        audioInterrupted: event.audioInterrupted,
        remoteCameraEnabled: event.remoteCameraEnabled,
      },
    }),

  onError: ({ message }) => set({ notice: message }),

  dismissNotice: () => set({ notice: null }),

  reset: () => set(initialState),
}));
