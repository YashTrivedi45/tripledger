import MaterialCommunityIcons from '@expo/vector-icons/MaterialCommunityIcons';
import { Tabs } from 'expo-router';
import { type ComponentProps } from 'react';
import { useTheme } from 'react-native-paper';

import { useUnreadCount } from '@/features/notifications/queries';

type IconName = ComponentProps<typeof MaterialCommunityIcons>['name'];

const TABS: { name: string; title: string; icon: IconName }[] = [
  { name: 'index', title: 'Activity', icon: 'bell' },
  { name: 'groups', title: 'Groups', icon: 'account-group' },
  { name: 'chats', title: 'Chat', icon: 'chat' },
  { name: 'expenses', title: 'Expenses', icon: 'receipt' },
  { name: 'profile', title: 'Profile', icon: 'account-circle' },
];

export default function TabsLayout() {
  const theme = useTheme();
  const unread = useUnreadCount().data ?? 0;
  return (
    <Tabs
      screenOptions={{
        tabBarActiveTintColor: theme.colors.primary,
        tabBarInactiveTintColor: theme.colors.onSurfaceVariant,
        tabBarStyle: { backgroundColor: theme.colors.surface },
        headerStyle: { backgroundColor: theme.colors.surface },
        headerTintColor: theme.colors.onSurface,
      }}
    >
      {TABS.map((tab) => (
        <Tabs.Screen
          key={tab.name}
          name={tab.name}
          options={{
            title: tab.title,
            tabBarBadge: tab.name === 'index' && unread > 0 ? (unread > 99 ? '99+' : unread) : undefined,
            tabBarIcon: ({ color, size }) => (
              <MaterialCommunityIcons name={tab.icon} color={color as string} size={size} />
            ),
          }}
        />
      ))}
    </Tabs>
  );
}
