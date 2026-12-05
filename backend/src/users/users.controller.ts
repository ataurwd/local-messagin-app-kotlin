import {
  Body,
  Controller,
  Delete,
  Get,
  Param,
  Patch,
  Post,
  Put,
  Query,
  UseGuards,
} from '@nestjs/common';
import { CurrentUser } from '../auth/decorators/current-user.decorator';
import { JwtAuthGuard } from '../auth/guards/jwt-auth.guard';
import { AuthenticatedUser } from '../auth/interfaces/jwt-payload.interface';
import { RegisterDeviceDto } from './dto/register-device.dto';
import { UpdateProfileDto } from './dto/update-profile.dto';
import { UploadPreKeyBundleDto } from './dto/upload-prekey-bundle.dto';
import { UsersService } from './users.service';

@Controller('users')
@UseGuards(JwtAuthGuard)
export class UsersController {
  constructor(private readonly usersService: UsersService) {}

  @Get('me')
  getMe(@CurrentUser() user: AuthenticatedUser) {
    return this.usersService.getMe(user.userId);
  }

  @Patch('me')
  updateProfile(@CurrentUser() user: AuthenticatedUser, @Body() dto: UpdateProfileDto) {
    return this.usersService.updateProfile(user.userId, dto);
  }

  @Get('search')
  searchUsers(@Query('q') query: string = '', @CurrentUser() user: AuthenticatedUser) {
    return this.usersService.searchUsers(query, user.userId);
  }

  @Get('me/devices')
  listDevices(@CurrentUser() user: AuthenticatedUser) {
    return this.usersService.listDevices(user.userId);
  }

  @Post('me/devices')
  registerDevice(@CurrentUser() user: AuthenticatedUser, @Body() dto: RegisterDeviceDto) {
    return this.usersService.registerOrUpdateDevice(user.userId, dto);
  }

  @Delete('me/devices/:deviceId')
  removeDevice(@CurrentUser() user: AuthenticatedUser, @Param('deviceId') deviceId: string) {
    return this.usersService.removeDevice(user.userId, deviceId);
  }

  @Put('me/keys')
  uploadPreKeyBundle(
    @CurrentUser() user: AuthenticatedUser,
    @Body() dto: UploadPreKeyBundleDto,
  ) {
    return this.usersService.uploadPreKeyBundle(user.userId, user.deviceId, dto);
  }

  @Get(':userId/keys')
  getPreKeyBundles(@Param('userId') targetUserId: string) {
    return this.usersService.getPreKeyBundles(targetUserId);
  }

  @Get(':userId')
  getPublicProfile(@Param('userId') targetUserId: string) {
    return this.usersService.getPublicProfile(targetUserId);
  }
}
