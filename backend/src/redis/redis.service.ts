import { Injectable, Logger, OnModuleDestroy, OnModuleInit } from '@nestjs/common';
import { ConfigService } from '@nestjs/config';
import Redis from 'ioredis';

@Injectable()
export class RedisService implements OnModuleInit, OnModuleDestroy {
  private readonly logger = new Logger(RedisService.name);
  private client: Redis | null = null;
  private isReady = false;

  constructor(private readonly configService: ConfigService) {}

  async onModuleInit(): Promise<void> {
    const redisUrl = this.configService.get<string>('REDIS_URL', 'redis://localhost:6379');
    this.client = new Redis(redisUrl, {
      lazyConnect: true,
      maxRetriesPerRequest: 2,
      retryStrategy: (times) => Math.min(times * 250, 3000),
    });

    this.client.on('ready', () => {
      this.isReady = true;
      this.logger.log('Connected to Redis');
    });

    this.client.on('error', (err) => {
      this.isReady = false;
      this.logger.warn(`Redis connection error: ${err.message}`);
    });

    try {
      await this.client.connect();
    } catch (err) {
      this.isReady = false;
      this.logger.warn(
        `Redis unavailable on startup (${(err as Error).message}); presence features will degrade gracefully`,
      );
    }
  }

  async onModuleDestroy(): Promise<void> {
    if (this.client) {
      await this.client.quit().catch(() => undefined);
    }
  }

  getClient(): Redis | null {
    return this.isReady ? this.client : null;
  }

  async isHealthy(): Promise<boolean> {
    if (!this.client || !this.isReady) {
      return false;
    }
    try {
      const pong = await this.client.ping();
      return pong === 'PONG';
    } catch {
      return false;
    }
  }

  async setUserOnline(userId: string, deviceId: string, socketId: string): Promise<void> {
    const client = this.getClient();
    if (!client) return;
    await client.hset(`presence:user:${userId}`, deviceId, socketId);
    await client.expire(`presence:user:${userId}`, 3600);
  }

  async setUserOffline(userId: string, deviceId: string): Promise<void> {
    const client = this.getClient();
    if (!client) return;
    await client.hdel(`presence:user:${userId}`, deviceId);
  }

  async getOnlineSocketIds(userId: string): Promise<string[]> {
    const client = this.getClient();
    if (!client) return [];
    const entries = await client.hvals(`presence:user:${userId}`);
    return entries;
  }
}
