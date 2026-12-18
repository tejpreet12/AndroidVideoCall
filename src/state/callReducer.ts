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
export type State = {
  connection: ConnectionStatus;
  roomId: string | null;
  address: string | null;
  call: CallStatus;
  hosts: DiscoveredHost[];
  media: Media;
  notice: string | null;
};
export type Action =
  | ({ type: 'connection' } & ConnectionStateEvent)
  | ({ type: 'hosts' } & HostsChangedEvent)
  | ({ type: 'call' } & CallStateEvent)
  | ({ type: 'media' } & MediaStateEvent)
  | ({ type: 'error' } & ErrorEvent)
  | { type: 'dismissNotice' }
  | { type: 'reset' };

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

export const initialState: State = {
  connection: 'stopped',
  roomId: null,
  address: null,
  call: 'idle',
  hosts: [],
  media: { micEnabled: true, cameraEnabled: true, frontCamera: true, audioInterrupted: false, remoteCameraEnabled: true },
  notice: null,
};

const CONNECTION_STATES: readonly string[] = Object.keys(STATUS_LABEL);
const CALL_STATES: readonly string[] = ['idle', 'calling', 'ringing', 'connecting', 'active'];

const noticeFor = (reason?: string) => (reason ? NOTICES[reason] ?? null : null);

export function callReducer(state: State, action: Action): State {
  switch (action.type) {
    case 'connection': {
      // Native sends plain strings; ignore anything this app version doesn't know.
      if (!CONNECTION_STATES.includes(action.state)) return state;
      const connection = action.state as ConnectionStatus;
      if (connection === 'stopped') return { ...state, connection, roomId: null, address: null };
      return {
        ...state,
        connection,
        roomId: action.roomId ?? state.roomId,
        address: action.address ?? state.address,
        notice: connection === 'failed' ? noticeFor(action.reason) : connection === 'connected' ? null : state.notice,
      };
    }
    case 'hosts':
      return { ...state, hosts: action.hosts };
    case 'call': {
      if (!CALL_STATES.includes(action.state)) return state;
      const call = action.state as CallStatus;
      if (call === 'idle') return { ...state, call, media: initialState.media, notice: noticeFor(action.reason) };
      return { ...state, call };
    }
    case 'media':
      return {
        ...state,
        media: {
          micEnabled: action.micEnabled,
          cameraEnabled: action.cameraEnabled,
          frontCamera: action.frontCamera,
          audioInterrupted: action.audioInterrupted,
          remoteCameraEnabled: action.remoteCameraEnabled,
        },
      };
    case 'error':
      return { ...state, notice: action.message };
    case 'dismissNotice':
      return { ...state, notice: null };
    case 'reset':
      return initialState;
  }
}
