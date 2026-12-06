import { post, get, put, del, postUpload } from '@ragagent/chat-kit/utils/request.ts'
import type { TenantInfo } from '../tenant'
import { tText } from '@ragagent/shared-utils/activeI18n'
import { idOf } from '@ragagent/shared-utils/id'
import type { LegacyFlat, LegacySuccess } from '../legacy.ts'
import type { components } from '@ragagent/api-client'

const t = (key: string) => tText(key)

// 用户登录接口
export type LoginRequest = components['schemas']['LoginRequest'] & Required<Pick<components['schemas']['LoginRequest'], 'email' | 'password'>>

export type LoginResponse = { success: boolean; message?: string; tenant?: components['schemas']['TenantRespVo'] | null } & Omit<components['schemas']['AuthLoginRespVo'], 'user' | 'activeTenant' | 'memberships'> & {
  user?: components['schemas']['User']
  activeTenant?: components['schemas']['TenantRespVo'] | null
  memberships?: MembershipInfo[]
}

export type OIDCAuthURLResponse = LegacyFlat & components['schemas']['OidcAuthUrlRespVo']

export type OIDCConfigResponse = LegacyFlat & components['schemas']['OidcConfigRespVo']

// 用户注册接口
export type RegisterRequest = components['schemas']['RegisterRequest'] & Required<Pick<components['schemas']['RegisterRequest'], 'email' | 'password' | 'username'>>

export type RegisterResponse = LegacySuccess<{ user: Pick<components['schemas']['User'], 'id' | 'username' | 'email'>; tenant: Pick<components['schemas']['TenantRespVo'], 'id' | 'name'> }>

// 用户偏好（与后端 types.UserPreferences 对齐，字段可选 = 没显式设置过）。
// 新加 key 时记得：后端 service.UpdateUserPreferences 也要在 merge 分支里
// 处理；前端调用方按需读 / 默认值降级。
export type UserPreferences = components['schemas']['UserPreferences']

// 用户信息接口
export type UserInfo = Omit<components['schemas']['UserInfoResponse'], 'tenantId'> & {
  tenantId: string
} & Required<Pick<components['schemas']['UserInfoResponse'], 'createdAt' | 'email' | 'id' | 'updatedAt' | 'username'>>

/**
 * 把后端返回的 user JSON 规范化成前端 UserInfo。
 *
 * 所有 setUser 调用统一走这个工厂，避免多处手写字段白名单漏拷。
 * **新增 user 字段请只改这里**。
 *
 * fallbackTenantId 是 tenantId 缺失时的兜底来源——
 *   - autoSetup 响应顶层有 tenant.id，但 user 对象上没有 tenantId
 *   - /auth/me 偶发只返回 user 不带 tenant 时也走兜底
 * 调用方按需传入；不传则保持空字符串。
 *
 * 字段读取统一走 `=== true` 而不是 `|| false`，对偶发非 boolean
 * 类型（后端某天传 1/0 或字符串）做严格收敛，避免把 truthy 字符串
 * 误判为权限通过。
 */
export function userInfoFromApi(
  u: any,
  fallbackTenantId?: string | number | null,
): UserInfo {
  const rawTenantId =
    u?.tenantId !== undefined && u?.tenantId !== null && u.tenantId !== ''
      ? u.tenantId
      : fallbackTenantId ?? ''
  // 对象 ID 是十进制字符串：保留原始精度，不做 Number() 往返（>2^53 会静默取整）。
  // 只接受非零的纯数字串；其它值（0 / "null" / NaN / 非数字）视作「无空间」。
  const normalizedTenantId = idOf(rawTenantId).trim()
  const tenantId = /^\d+$/.test(normalizedTenantId) && normalizedTenantId !== '0'
    ? normalizedTenantId
    : ''
  return {
    id: u?.id || '',
    username: u?.username || '',
    email: u?.email || '',
    avatar: u?.avatar,
    tenantId,
    canAccessAllTenants: u?.canAccessAllTenants === true,
    isSystemAdmin: u?.isSystemAdmin === true,
    preferences: u?.preferences,
    createdAt: u?.createdAt || new Date().toISOString(),
    updatedAt: u?.updatedAt || new Date().toISOString(),
  }
}

// 空间信息接口真源在 `api/tenant`；这里只 re-export，保持 auth 侧既有 import 路径可用。
export type { TenantInfo }

// 知识库信息接口
export type KnowledgeBaseInfo = Omit<components['schemas']['KnowledgeBaseResponse'], 'tenantId'> & {
  tenantId: string
  // creatorId is the user id of whoever created the KB; nullable for
  // legacy KB data.
} & Required<Pick<components['schemas']['KnowledgeBaseResponse'], 'createdAt' | 'description' | 'id' | 'name' | 'updatedAt'>>

// 模型信息接口
export type ModelInfo = components['schemas']['ModelDetailRespVo'] & Required<Pick<components['schemas']['ModelDetailRespVo'], 'createdAt' | 'id' | 'name' | 'source' | 'type' | 'updatedAt'>>

/**
 * 用户登录
 */
export async function login(data: LoginRequest): Promise<LoginResponse> {
  try {
    const response = await post('/api/admin/v1/auth/login', data)
    // 后端 200 裸 AuthLoginResponse（§2.1）；本函数保留 success 包装供视图分支
    return { ...(response as object), success: true } as unknown as LoginResponse
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.loginFailed')
    }
  }
}

/**
 * 获取 OIDC 登录跳转地址
 */
export async function getOIDCAuthorizationURL(redirectURI: string): Promise<OIDCAuthURLResponse> {
  try {
    const response = await get(`/api/admin/v1/auth/oidc/url?redirect_uri=${encodeURIComponent(redirectURI)}`)
    return response as unknown as OIDCAuthURLResponse
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.loginFailed')
    }
  }
}

/**
 * 获取 OIDC 登录配置
 */
export async function getOIDCConfig(): Promise<OIDCConfigResponse> {
  try {
    const response = await get('/api/admin/v1/auth/oidc/config')
    return { ...(response as object), success: true } as unknown as OIDCConfigResponse
  } catch (error: any) {
    return {
      success: false,
      enabled: false,
      message: error.message || t('error.auth.loginFailed')
    }
  }
}

/**
 * 获取认证配置（仅返回前端渲染需要的公开字段，例如注册模式）。
 *
 * 后端通过 `auth.registrationMode` 控制是否允许自助注册：
 *   - "self_serve"  保留现有自助注册入口（默认）
 *   - "invite_only" 关闭注册，要求管理员邀请
 *
 * 失败时回落到 self_serve，避免接口异常导致注册入口直接消失。
 */
export type AuthConfigResponse = LegacyFlat & components['schemas']['AuthConfigRespVo'] & Required<Pick<components['schemas']['AuthConfigRespVo'], 'complexPasswordEnabled' | 'edition' | 'registrationMode'>>

export async function getAuthConfig(): Promise<AuthConfigResponse> {
  try {
    const response = await get('/api/admin/v1/auth/config')
    return { ...(response as object), success: true } as unknown as AuthConfigResponse
  } catch {
    return { success: false, registrationMode: 'self_serve', complexPasswordEnabled: false, edition: 'standard' }
  }
}

/**
 * 用户注册
 */
export async function register(data: RegisterRequest): Promise<RegisterResponse> {
  try {
    // 后端注册成功 201 返回裸 User（§2.1）；本函数保留 success 包装供视图分支
    await post('/api/admin/v1/auth/register', data)
    return { success: true }
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.registerFailed')
    }
  }
}

/**
 * Lite 版自动初始化（创建默认用户/空间 + 签发令牌）
 */
export async function autoSetup(): Promise<LoginResponse> {
  try {
    const response = await post('/api/admin/v1/auth/auto-setup', {})
    return { ...(response as object), success: true } as unknown as LoginResponse
  } catch (error: any) {
    return {
      success: false,
      message: 'Auto-setup unavailable'
    }
  }
}

/**
 * Membership row returned alongside /auth/me. Mirrors the LoginResponse
 * shape so the frontend can refresh `currentTenantRole` on every page
 * load — without it, role changes after login (e.g. an Owner demoting
 * us in a peer tenant) stay invisible until the user logs out and back
 * in.
 */
export type MembershipInfo = Omit<components['schemas']['MembershipVo'], 'tenantName' | 'role'> & {
  tenantName?: string
  role: string
} & Required<Pick<components['schemas']['MembershipVo'], 'tenantId'>>

/**
 * 获取当前用户信息
 */
/** /auth/me 的客户端能力视图（OpenAPI 未声明独立 schema）。 */
export type AuthCapabilities = components['schemas']['UserCapabilitiesVo'] & Required<Pick<components['schemas']['UserCapabilitiesVo'], 'autoAcceptInvitation' | 'canCreateTenant'>>

export async function getCurrentUser(): Promise<{ user: UserInfo; tenant?: TenantInfo | null; memberships?: MembershipInfo[]; tenantRequired?: boolean; capabilities?: AuthCapabilities; preferenceDefaults?: { browserSearchInstructions: string } }> {
  try {
    const response = await get('/api/admin/v1/auth/me')
    return response as unknown as { user: UserInfo; tenant?: TenantInfo | null; memberships?: MembershipInfo[]; tenantRequired?: boolean; capabilities?: AuthCapabilities; preferenceDefaults?: { browserSearchInstructions: string } }
  } catch (error: any) {
    throw new Error(error.message || t('error.auth.getUserFailed'))
  }
}

/**
 * 更新当前用户的偏好设置（PATCH 语义：只发要改的字段，后端只覆盖发了的 key，
 * 其它 key 保持不变）。后端会返回更新后的完整 preferences 对象。
 */
export async function updateMyPreferences(
  patch: Partial<UserPreferences>,
): Promise<{ success: boolean; data?: UserPreferences; message?: string }> {
  try {
    const response = await put('/api/admin/v1/auth/me/preferences', patch)
    return { data: response as unknown as UserPreferences, success: true }
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.updatePreferencesFailed'),
    }
  }
}

/**
 * 刷新Token
 */
export async function refreshToken(refreshToken: string): Promise<{ success: boolean; data?: { token: string; refreshToken: string }; message?: string }> {
  try {
    const response: any = await post('/api/admin/v1/auth/refresh', { refreshToken })
    // 后端 200 裸 TokenPairResponse {token, refreshToken}（§2.1）
    if (response && response.token) {
      return {
        success: true,
        data: { token: response.token, refreshToken: response.refreshToken },
      }
    }

    return {
      success: false,
      message: response?.message || t('error.auth.refreshTokenFailed')
    }
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.refreshTokenFailed')
    }
  }
}

/**
 * 用户登出
 */
export async function logout(): Promise<{ success: boolean; message?: string }> {
  try {
    await post('/api/admin/v1/auth/logout', {})
    return {
      success: true
    }
  } catch (error: any) {
    return {
      success: false,
      message: error.message || t('error.auth.logoutFailed')
    }
  }
}

export type ChangePasswordRequest = components['schemas']['ChangePasswordRequest'] & Required<Pick<components['schemas']['ChangePasswordRequest'], 'newPassword' | 'oldPassword'>>

/** Map change-password API failures to localized UI strings. */
export function resolveChangePasswordError(error: any): string {
  const details =
    typeof error?.error?.details === 'string'
      ? error.error.details
      : typeof error?.details === 'string'
        ? error.details
        : ''
  switch (details) {
    case 'invalid_old_password':
      return t('userProfile.changePassword.failed')
    case 'password_policy':
      return t('userProfile.changePassword.policyFailed')
    case 'same_password':
      return t('userProfile.changePassword.sameAsCurrent')
    default:
      return error?.message || t('userProfile.changePassword.failed')
  }
}

/**
 * Self-service password rotation. On success the backend revokes every
 * outstanding session for the caller, so the client should clear local
 * auth state and send the user back to /login.
 */
export async function changePassword(
  data: ChangePasswordRequest,
): Promise<{ success: boolean; message?: string }> {
  try {
    await post('/api/admin/v1/auth/change-password', data)
    return { success: true }
  } catch (error: any) {
    return {
      success: false,
      message: resolveChangePasswordError(error),
    }
  }
}

export type InviteLookup = components['schemas']['InvitationLookupRespVo'] & Required<Pick<components['schemas']['InvitationLookupRespVo'], 'expiresAt' | 'role' | 'tenantId'>>

export type RegisterByInviteRequest = components['schemas']['RegisterByInviteRequest'] & Required<Pick<components['schemas']['RegisterByInviteRequest'], 'email' | 'password' | 'token' | 'username'>>

export async function getInvitationByToken(token: string): Promise<InviteLookup> {
  // 后端返回信封 {code,message,data}，**响应拦截器已就地解包** ⇒ 运行时拿到的是 InviteLookup 本身。
  // 失败（410 失效/过期等）由拦截器 reject，交由调用方 catch 处理。
  const response = await post(`/api/admin/v1/auth/invitations/lookup`, { token })
  return response as unknown as InviteLookup
}

/**
 * Complete registration via a share-link token. The invitee supplies
 * their own email — the token is the authorisation, not an identity
 * lock.
 */
export async function registerByInvite(data: RegisterByInviteRequest): Promise<LoginResponse> {
  try {
    const response = await post('/api/admin/v1/auth/register-by-invite', data)
    return response as unknown as LoginResponse
  } catch (error: any) {
    return { success: false, message: error.message || t('error.auth.registerFailed') }
  }
}

/**
 * 上传/替换当前用户头像（POST multipart）。返回新的头像 URL；
 * 图片由后端校验格式（PNG/JPEG/WebP/GIF）与大小（≤256KB）。
 */
export async function uploadMyAvatar(file: File): Promise<{ avatar: string }> {
  const form = new FormData()
  form.append('file', file)
  const response = await postUpload('/api/admin/v1/auth/me/avatar', form)
  return response as unknown as { avatar: string }
}

/** 清除当前用户头像（幂等）。 */
export async function deleteMyAvatar(): Promise<void> {
  await del('/api/admin/v1/auth/me/avatar')
}
