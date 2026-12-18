import { useEffect } from 'react';
import NativeLocalCall from '../../specs/NativeLocalCall';
import { useCallStore } from './callStore';

/**
 * Use once, in App: forwards each native event to its store action. Subscribes exactly once and removes all five
 * subscriptions on unmount, so listeners are never duplicated.
 */
export function useNativeCallEvents() {
  useEffect(() => {
    const store = useCallStore.getState();
    const subscriptions = [
      NativeLocalCall.onConnectionState(store.onConnectionState),
      NativeLocalCall.onHostsChanged(store.onHostsChanged),
      NativeLocalCall.onCallState(store.onCallState),
      NativeLocalCall.onMediaState(store.onMediaState),
      NativeLocalCall.onError(store.onError),
    ];
    return () => subscriptions.forEach(s => s.remove());
  }, []);
}
