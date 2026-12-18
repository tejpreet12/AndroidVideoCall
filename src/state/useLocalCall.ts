import { useEffect, useReducer, type Dispatch } from 'react';
import NativeLocalCall from '../../specs/NativeLocalCall';
import { callReducer, initialState, type Action, type State } from './callReducer';

/** Use once, in App: subscribes to every native event exactly once and removes them all on unmount. */
export function useLocalCall(): { state: State; dispatch: Dispatch<Action> } {
  const [state, dispatch] = useReducer(callReducer, initialState);

  useEffect(() => {
    const subscriptions = [
      NativeLocalCall.onConnectionState(e => dispatch({ ...e, type: 'connection' })),
      NativeLocalCall.onHostsChanged(e => dispatch({ ...e, type: 'hosts' })),
      NativeLocalCall.onCallState(e => dispatch({ ...e, type: 'call' })),
      NativeLocalCall.onMediaState(e => dispatch({ ...e, type: 'media' })),
      NativeLocalCall.onError(e => dispatch({ ...e, type: 'error' })),
    ];
    return () => subscriptions.forEach(s => s.remove());
  }, []);

  return { state, dispatch };
}
