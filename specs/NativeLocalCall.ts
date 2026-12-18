import type { CodegenTypes, TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export type ServerInfo = { roomId: string; ip: string; port: number };
export type ConnectionStateEvent = {
  state: string;
  roomId?: string;
  address?: string;
  reason?: string;
};
export type DiscoveredHost = { name: string; host: string; port: number };
export type HostsChangedEvent = { hosts: DiscoveredHost[] };
export type CallStateEvent = { state: string; reason?: string };
export type MediaStateEvent = {
  micEnabled: boolean;
  cameraEnabled: boolean;
  frontCamera: boolean;
  audioInterrupted: boolean;
  remoteCameraEnabled: boolean;
};
export type ErrorEvent = { code: string; message: string };

export interface Spec extends TurboModule {
  startLocalServer(): Promise<ServerInfo>;
  stopLocalServer(): void;
  startDiscovery(): void;
  stopDiscovery(): void;
  connectToHost(ip: string, port: number): void;
  disconnect(): void;
  startVideoCall(): void;
  acceptCall(): void;
  rejectCall(): void;
  endCall(): void;
  switchCamera(): void;
  toggleMicrophone(): void;
  toggleCamera(): void;
  readonly onConnectionState: CodegenTypes.EventEmitter<ConnectionStateEvent>;
  readonly onHostsChanged: CodegenTypes.EventEmitter<HostsChangedEvent>;
  readonly onCallState: CodegenTypes.EventEmitter<CallStateEvent>;
  readonly onMediaState: CodegenTypes.EventEmitter<MediaStateEvent>;
  readonly onError: CodegenTypes.EventEmitter<ErrorEvent>;
}

export default TurboModuleRegistry.getEnforcing<Spec>('NativeLocalCall');
