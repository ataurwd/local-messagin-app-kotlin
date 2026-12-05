export interface JwtPayload {
  sub: string;
  deviceId: string;
  username?: string | null;
}

export interface AuthenticatedUser {
  userId: string;
  deviceId: string;
  username?: string | null;
}
