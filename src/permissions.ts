import { PermissionsAndroid, Platform, type Permission } from 'react-native';

export type PermissionResult = 'granted' | 'denied' | 'blocked';

const { CAMERA, RECORD_AUDIO, POST_NOTIFICATIONS, ACCESS_LOCAL_NETWORK } = PermissionsAndroid.PERMISSIONS;
const CALL_PERMISSIONS: Permission[] = [CAMERA, RECORD_AUDIO];
const apiLevel = Number(Platform.Version);

function summarize(results: (string | undefined)[]): PermissionResult {
  if (results.every(r => r === PermissionsAndroid.RESULTS.GRANTED)) return 'granted';
  return results.includes(PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN) ? 'blocked' : 'denied';
}

/** Camera + microphone. Also asks for notifications (API 33+) for the ongoing-call notice; that answer is ignored. */
export async function ensureCallPermissions(): Promise<PermissionResult> {
  const wanted = apiLevel >= 33 ? [...CALL_PERMISSIONS, POST_NOTIFICATIONS] : CALL_PERMISSIONS;
  const results = await PermissionsAndroid.requestMultiple(wanted);
  return summarize(CALL_PERMISSIONS.map(p => results[p]));
}

export async function hasCallPermissions(): Promise<boolean> {
  const checks = await Promise.all(CALL_PERMISSIONS.map(p => PermissionsAndroid.check(p)));
  return checks.every(Boolean);
}

/** Android 17 (API 37) blocks every LAN socket until this runtime permission is granted, whatever the targetSdk. */
export async function ensureLocalNetworkPermission(): Promise<PermissionResult> {
  if (apiLevel < 37) return 'granted';
  return summarize([await PermissionsAndroid.request(ACCESS_LOCAL_NETWORK)]);
}
