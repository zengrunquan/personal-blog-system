<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { EditorContent, useEditor } from '@tiptap/vue-3'
import StarterKit from '@tiptap/starter-kit'
import Link from '@tiptap/extension-link'
import Image from '@tiptap/extension-image'
import {
  Bold,
  Code2,
  FileUp,
  FolderUp,
  Heading1,
  Heading2,
  ImagePlus,
  Images,
  Italic,
  Link2,
  List,
  ListOrdered,
  Quote,
  Redo2,
  Undo2,
} from 'lucide-vue-next'
import { uploadApi } from '@/api/blog'
import { AppError, type UploadResult } from '@/api/types'

const MAX_BATCH_FILES = 10

type UploadMode = 'auto' | 'batch'

const props = withDefaults(defineProps<{ modelValue: string; disabled?: boolean }>(), {
  disabled: false,
})
const emit = defineEmits<{
  'update:modelValue': [value: string]
  'uploading-change': [value: boolean]
}>()
const imageInput = ref<HTMLInputElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const uploadError = ref('')
const uploadStatus = ref('')
const uploading = ref(false)
let imageUploadMode: UploadMode = 'auto'
let fileUploadMode: UploadMode = 'auto'
let isAlive = true

const editor = useEditor({
  content: props.modelValue,
  editable: !props.disabled,
  extensions: [
    StarterKit,
    Link.configure({ openOnClick: false, HTMLAttributes: { rel: 'noopener noreferrer nofollow' } }),
    Image.configure({ allowBase64: false }),
  ],
  editorProps: {
    attributes: {
      class: 'editor-content',
      'aria-label': '文章正文编辑器',
    },
  },
  onUpdate: ({ editor: current }) => {
    emit('update:modelValue', current.getHTML())
  },
})

watch(
  () => props.modelValue,
  (value) => {
    if (editor.value && editor.value.getHTML() !== value)
      editor.value.commands.setContent(value, false)
  },
)

watch(
  () => props.disabled,
  (disabled) => {
    // 保存锁只改变交互权限，不能把 TipTap 的程序性更新当成用户编辑。
    editor.value?.setEditable(!disabled, false)
  },
)

function setLink(): void {
  if (!editor.value || props.disabled) return
  const previous = editor.value.getAttributes('link').href as string | undefined
  const href = window.prompt('请输入链接地址', previous ?? 'https://')
  if (href === null) return
  if (href.trim() === '') {
    editor.value.chain().focus().extendMarkRange('link').unsetLink().run()
    return
  }
  editor.value.chain().focus().extendMarkRange('link').setLink({ href: href.trim() }).run()
}

function triggerImagePicker(mode: UploadMode): void {
  imageUploadMode = mode
  imageInput.value?.click()
}

function triggerFilePicker(mode: UploadMode): void {
  fileUploadMode = mode
  fileInput.value?.click()
}

function buildAttachmentHtml(item: UploadResult): string {
  const safeName = item.originalName.replace(/[<>&"']/g, '')
  const safeUrl = item.url.replace(/[<>&"']/g, '')
  return `<p><a href="${safeUrl}" rel="nofollow">下载附件：${safeName}</a></p>`
}

async function uploadImage(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  const mode = imageUploadMode
  imageUploadMode = 'auto'
  const currentEditor = editor.value

  if (files.length === 0 || !currentEditor || props.disabled || uploading.value) {
    input.value = ''
    return
  }

  if (files.length > MAX_BATCH_FILES) {
    uploadStatus.value = ''
    uploadError.value = `单次最多批量上传 ${MAX_BATCH_FILES} 张图片`
    input.value = ''
    return
  }

  const useBatch = mode === 'batch' || files.length > 1
  uploading.value = true
  emit('uploading-change', true)
  uploadError.value = ''
  uploadStatus.value = useBatch ? `正在批量上传 ${files.length} 张图片…` : '正在上传图片…'

  try {
    if (useBatch) {
      const uploadedList = await uploadApi.imagesBatch(files)
      if (!isAlive || editor.value !== currentEditor) return
      if (uploadedList.length === 1 && uploadedList[0]) {
        currentEditor
          .chain()
          .focus()
          .setImage({ src: uploadedList[0].url, alt: uploadedList[0].originalName })
          .run()
      } else if (uploadedList.length > 1) {
        const nodes = uploadedList.map((item) => ({
          type: 'image',
          attrs: { src: item.url, alt: item.originalName },
        }))
        currentEditor.chain().focus().insertContent(nodes).run()
      }
      uploadStatus.value = `已批量上传并插入 ${uploadedList.length} 张图片`
    } else {
      const uploaded = await uploadApi.image(files[0])
      if (!isAlive || editor.value !== currentEditor) return
      currentEditor
        .chain()
        .focus()
        .setImage({ src: uploaded.url, alt: uploaded.originalName })
        .run()
      uploadStatus.value = ''
    }
  } catch (error) {
    if (!isAlive || editor.value !== currentEditor) return
    uploadStatus.value = ''
    uploadError.value = error instanceof AppError ? error.message : '图片上传失败'
    console.error(
      `[DEBUG] ${new Date().toISOString()} [RichTextEditor.uploadImage] 上传失败`,
      error,
    )
  } finally {
    if (isAlive && editor.value === currentEditor) {
      uploading.value = false
      emit('uploading-change', false)
    }
    input.value = ''
  }
}

async function uploadFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  const mode = fileUploadMode
  fileUploadMode = 'auto'
  const currentEditor = editor.value

  if (files.length === 0 || !currentEditor || props.disabled || uploading.value) {
    input.value = ''
    return
  }

  if (files.length > MAX_BATCH_FILES) {
    uploadStatus.value = ''
    uploadError.value = `单次最多批量上传 ${MAX_BATCH_FILES} 个附件`
    input.value = ''
    return
  }

  const useBatch = mode === 'batch' || files.length > 1
  uploading.value = true
  emit('uploading-change', true)
  uploadError.value = ''
  uploadStatus.value = useBatch ? `正在批量上传 ${files.length} 个附件…` : '正在上传附件…'

  try {
    if (useBatch) {
      const uploadedList = await uploadApi.filesBatch(files)
      if (!isAlive || editor.value !== currentEditor) return
      const html = uploadedList.map(buildAttachmentHtml).join('')
      if (html) {
        currentEditor.chain().focus().insertContent(html).run()
      }
      uploadStatus.value = `已批量上传并插入 ${uploadedList.length} 个附件`
    } else {
      const uploaded = await uploadApi.file(files[0])
      if (!isAlive || editor.value !== currentEditor) return
      currentEditor.chain().focus().insertContent(buildAttachmentHtml(uploaded)).run()
      uploadStatus.value = ''
    }
  } catch (error) {
    if (!isAlive || editor.value !== currentEditor) return
    uploadStatus.value = ''
    uploadError.value = error instanceof AppError ? error.message : '附件上传失败'
    console.error(`[DEBUG] ${new Date().toISOString()} [RichTextEditor.uploadFile] 上传失败`, error)
  } finally {
    if (isAlive && editor.value === currentEditor) {
      uploading.value = false
      emit('uploading-change', false)
    }
    input.value = ''
  }
}

onBeforeUnmount(() => {
  isAlive = false
  editor.value?.destroy()
})
</script>

<template>
  <div class="rich-editor">
    <div v-if="editor" class="editor-toolbar" aria-label="编辑工具栏">
      <button
        type="button"
        title="一级标题"
        :disabled="disabled"
        :class="{ active: editor.isActive('heading', { level: 1 }) }"
        @click="editor.chain().focus().toggleHeading({ level: 1 }).run()"
      >
        <Heading1 :size="18" />
      </button>
      <button
        type="button"
        title="二级标题"
        :disabled="disabled"
        :class="{ active: editor.isActive('heading', { level: 2 }) }"
        @click="editor.chain().focus().toggleHeading({ level: 2 }).run()"
      >
        <Heading2 :size="18" />
      </button>
      <button
        type="button"
        title="粗体"
        :disabled="disabled"
        :class="{ active: editor.isActive('bold') }"
        @click="editor.chain().focus().toggleBold().run()"
      >
        <Bold :size="18" />
      </button>
      <button
        type="button"
        title="斜体"
        :disabled="disabled"
        :class="{ active: editor.isActive('italic') }"
        @click="editor.chain().focus().toggleItalic().run()"
      >
        <Italic :size="18" />
      </button>
      <button
        type="button"
        title="无序列表"
        :disabled="disabled"
        :class="{ active: editor.isActive('bulletList') }"
        @click="editor.chain().focus().toggleBulletList().run()"
      >
        <List :size="18" />
      </button>
      <button
        type="button"
        title="有序列表"
        :disabled="disabled"
        :class="{ active: editor.isActive('orderedList') }"
        @click="editor.chain().focus().toggleOrderedList().run()"
      >
        <ListOrdered :size="18" />
      </button>
      <button
        type="button"
        title="引用"
        :disabled="disabled"
        :class="{ active: editor.isActive('blockquote') }"
        @click="editor.chain().focus().toggleBlockquote().run()"
      >
        <Quote :size="18" />
      </button>
      <button
        type="button"
        title="代码块"
        :disabled="disabled"
        :class="{ active: editor.isActive('codeBlock') }"
        @click="editor.chain().focus().toggleCodeBlock().run()"
      >
        <Code2 :size="18" />
      </button>
      <button
        type="button"
        title="链接"
        :disabled="disabled"
        :class="{ active: editor.isActive('link') }"
        @click="setLink"
      >
        <Link2 :size="18" />
      </button>
      <button
        type="button"
        title="上传图片"
        :disabled="disabled || uploading"
        @click="triggerImagePicker('auto')"
      >
        <ImagePlus :size="18" />
      </button>
      <button
        type="button"
        title="批量上传图片"
        :disabled="disabled || uploading"
        @click="triggerImagePicker('batch')"
      >
        <Images :size="18" />
      </button>
      <button
        type="button"
        title="上传附件"
        :disabled="disabled || uploading"
        @click="triggerFilePicker('auto')"
      >
        <FileUp :size="18" />
      </button>
      <button
        type="button"
        title="批量上传附件"
        :disabled="disabled || uploading"
        @click="triggerFilePicker('batch')"
      >
        <FolderUp :size="18" />
      </button>
      <span class="toolbar-spacer"></span>
      <button
        type="button"
        title="撤销"
        :disabled="disabled || !editor.can().undo()"
        @click="editor.chain().focus().undo().run()"
      >
        <Undo2 :size="18" />
      </button>
      <button
        type="button"
        title="重做"
        :disabled="disabled || !editor.can().redo()"
        @click="editor.chain().focus().redo().run()"
      >
        <Redo2 :size="18" />
      </button>
    </div>
    <EditorContent :editor="editor" />
    <input
      ref="imageInput"
      class="visually-hidden"
      type="file"
      multiple
      accept="image/jpeg,image/png,image/gif,image/webp"
      :disabled="disabled || uploading"
      @change="uploadImage"
    />
    <input
      ref="fileInput"
      class="visually-hidden"
      type="file"
      multiple
      :disabled="disabled || uploading"
      @change="uploadFile"
    />
    <p v-if="uploadStatus" class="upload-status" role="status">{{ uploadStatus }}</p>
    <p v-if="uploadError" class="field-error" role="alert">{{ uploadError }}</p>
  </div>
</template>

<style scoped>
.rich-editor {
  border: 1px solid var(--line);
  background: #fffdfa;
}

.editor-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 0.2rem;
  padding: 0.5rem;
  border-bottom: 1px solid var(--line);
  background: var(--paper-deep);
}

.editor-toolbar button {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: 1px solid transparent;
  background: transparent;
  cursor: pointer;
}

.editor-toolbar button:hover:not(:disabled),
.editor-toolbar button.active {
  color: var(--vermilion);
  border-color: var(--line);
  background: var(--paper-light);
}

.editor-toolbar button:disabled {
  cursor: not-allowed;
  opacity: 0.35;
}

.toolbar-spacer {
  flex: 1;
}

:deep(.editor-content) {
  min-height: 420px;
  padding: 1.25rem 1.4rem;
  outline: 0;
  font-family: var(--serif);
  line-height: 1.9;
}

:deep(.editor-content h1),
:deep(.editor-content h2) {
  line-height: 1.4;
}

:deep(.editor-content blockquote) {
  margin-left: 0;
  padding-left: 1rem;
  border-left: 3px solid var(--vermilion);
  color: var(--ink-soft);
}

:deep(.editor-content pre) {
  overflow-x: auto;
  padding: 1rem;
  color: var(--paper-light);
  background: var(--ink);
}

:deep(.editor-content img) {
  max-height: 520px;
  margin: 1.5rem auto;
  object-fit: contain;
}

.upload-status {
  margin: 0;
  padding: 0 1rem 0.7rem;
  color: var(--ink-soft);
  font-size: 0.85rem;
}

.field-error {
  padding: 0 1rem 0.7rem;
}

.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
}

@media (max-width: 640px) {
  :deep(.editor-content) {
    min-height: 340px;
    padding: 1rem;
  }
}
</style>
