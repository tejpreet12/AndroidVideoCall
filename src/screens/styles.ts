import { StyleSheet } from 'react-native';

export const common = StyleSheet.create({
  screen: { flex: 1, padding: 24, gap: 16 },
  title: { fontSize: 28, fontWeight: '700', color: '#111' },
  label: { fontSize: 14, color: '#666' },
  value: { fontSize: 18, color: '#111' },
  roomId: { fontSize: 40, fontWeight: '800', letterSpacing: 4, color: '#111' },
  status: { fontSize: 16, fontWeight: '600', color: '#1565c0' },
  notice: { backgroundColor: '#fdecea', color: '#b71c1c', padding: 12, borderRadius: 8, fontSize: 15 },
  row: { flexDirection: 'row', gap: 12, alignItems: 'center' },
  spacer: { flex: 1 },
  gap: { gap: 12 },
});
