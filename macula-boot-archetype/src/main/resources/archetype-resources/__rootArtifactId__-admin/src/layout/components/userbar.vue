<!--
  - Copyright (c) 2023 Macula
  -   macula.dev, China
  -
  - Licensed under the Apache License, Version 2.0 (the "License");
  - you may not use this file except in compliance with the License.
  - You may obtain a copy of the License at
  -
  -    http://www.apache.org/licenses/LICENSE-2.0
  -
  - Unless required by applicable law or agreed to in writing, software
  - distributed under the License is distributed on an "AS IS" BASIS,
  - WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  - See the License for the specific language governing permissions and
  - limitations under the License.
  -->

<template>
  <div class="user-bar">
    <div class="screen panel-item hidden-sm-and-down" @click="screen">
      <el-icon>
        <el-icon-full-screen/>
      </el-icon>
    </div>
    <tenant></tenant>
    <el-dropdown class="user panel-item" trigger="click" @command="handleUser">
      <div class="user-avatar">
        <el-avatar :size="30">{{ userNameF }}</el-avatar>
        <label>{{ userName }}</label>
        <el-icon class="el-icon--right">
          <el-icon-arrow-down/>
        </el-icon>
      </div>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item command="clearCache">清除缓存</el-dropdown-item>
          <el-dropdown-item command="outLogin" divided>退出登录</el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>

</template>

<script>
import {ElMessageBox, ElLoading, ElMessage} from 'element-plus'
import {useTenantStore} from '@/stores/tenant'
import {mapActions} from 'pinia'
import {logout} from '@/utils/adminAuthSession'

export default {
  data() {
    return {userName: '', userNameF: '', isLoggingOut: false}
  },
  created() {
    const user = this.$TOOL.data.get('USER_INFO')
    this.userName = user.username
    this.userNameF = user.username.substring(0, 1)
  },
  methods: {
    ...mapActions(useTenantStore, ['clearTenantOptions']),
    async handleUser(command) {
      if (this.isLoggingOut || !['clearCache', 'outLogin'].includes(command)) return
      const clearCache = command === 'clearCache'
      this.isLoggingOut = true
      try {
        if (clearCache) await ElMessageBox.confirm('清除缓存将退出当前会话并重置本地设置，是否继续？', '提示', {
          type: 'warning', confirmButtonText: clearCache ? '清除' : '退出', confirmButtonClass: 'el-button--danger'
        })
      } catch {
        this.isLoggingOut = false
        return
      }
      try {
        const target = await logout({localOnly: clearCache})
        if (target) { window.location.assign(target); return }
        this.clearTenantOptions()
        if (clearCache) {
          const loading = ElLoading.service({fullscreen: true})
          this.$TOOL.data.clear()
          await this.$router.replace({path: '/login'})
          loading.close()
          location.reload()
        } else {
          await this.$router.replace({path: '/login'})
        }
      } catch {
        ElMessage.error('退出登录失败，请稍后重试。')
      } finally {
        this.isLoggingOut = false
      }
    },
    screen() {
      this.$TOOL.screen(document.documentElement)
    }
  }
}
</script>

<style scoped>
.user-bar {
  display: flex;
  align-items: center;
  height: 100%;
}

.user-bar .panel-item {
  padding: 0 10px;
  cursor: pointer;
  height: 100%;
  display: flex;
  align-items: center;
}

.user-bar .panel-item i {
  font-size: 16px;
}

.user-bar .panel-item:hover {
  background: rgba(0, 0, 0, 0.1);
}

.user-bar .user-avatar {
  height: 49px;
  display: flex;
  align-items: center;
}

.user-bar .user-avatar label {
  display: inline-block;
  margin-left: 5px;
  font-size: 12px;
  cursor: pointer;
}

.msg-list li {
  border-top: 1px solid #eee;
}

.msg-list li a {
  display: flex;
  padding: 20px;
}

.msg-list li a:hover {
  background: #ecf5ff;
}

.msg-list__icon {
  width: 40px;
  margin-right: 15px;
}

.msg-list__main {
  flex: 1;
}

.msg-list__main h2 {
  font-size: 15px;
  font-weight: normal;
  color: #333;
}

.msg-list__main p {
  font-size: 12px;
  color: #999;
  line-height: 1.8;
  margin-top: 5px;
}

.msg-list__time {
  width: 100px;
  text-align: right;
  color: #999;
}

.dark .msg-list__main h2 {
  color: #d0d0d0;
}

.dark .msg-list li {
  border-top: 1px solid #363636;
}

.dark .msg-list li a:hover {
  background: #383838;
}
</style>
    