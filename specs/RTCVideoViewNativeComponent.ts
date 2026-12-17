import type { ViewProps } from 'react-native';
import { codegenNativeComponent } from 'react-native';

export interface NativeProps extends ViewProps {
  // 'local' | 'remote' (codegen needs a plain string)
  streamKind: string;
  mirror: boolean;
}

export default codegenNativeComponent<NativeProps>('RTCVideoView');
