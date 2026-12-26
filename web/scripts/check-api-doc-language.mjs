import console from 'node:console'
import { readFileSync } from 'node:fs'
import path from 'node:path'
import process from 'node:process'
import { fileURLToPath } from 'node:url'
import { parseDocument } from 'yaml'

// 默认检查仓库契约；传入文件路径或 - 可检查指定文件或标准输入。
const input = process.argv[2] ?? path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../contracts/openapi.yaml')
const methods = new Set(['get', 'post', 'put', 'patch', 'delete', 'options', 'head', 'trace'])
const errors = new Set()
let operationCount = 0
let fieldCount = 0

function requireChinese(value, location) {
  if (typeof value !== 'string' || !/\p{Script=Han}/u.test(value)) {
    errors.add(`${location}：必须提供中文说明`)
  }
}

function checkParameters(parameters, location) {
  for (const [index, parameter] of (parameters ?? []).entries()) {
    if (!parameter.$ref) requireChinese(parameter.description, `${location}[${index}].description`)
  }
}

// 只约束可读文案；路径、字段名、枚举、operationId 和实际返回示例保留技术标识。
function inspect(value, location = '文档') {
  if (!value || typeof value !== 'object') return
  if (Array.isArray(value)) {
    value.forEach((item, index) => inspect(item, `${location}[${index}]`))
    return
  }
  for (const [key, child] of Object.entries(value)) {
    if (['summary', 'description', 'title'].includes(key) && typeof child === 'string') {
      requireChinese(child, `${location}.${key}`)
    }
    if (key === 'properties') {
      for (const [field, schema] of Object.entries(child)) {
        fieldCount++
        requireChinese(schema.description, `${location}.properties.${field}.description`)
      }
    }
    // 示例值和默认值可能是协议固定英文或业务原始数据，不能强制翻译。
    if (!['example', 'default', 'enum', 'const'].includes(key) && !(key === 'value' && location.includes('.examples.'))) {
      inspect(child, `${location}.${key}`)
    }
  }
}

try {
  const document = parseDocument(readFileSync(input === '-' ? 0 : input, 'utf8'))
  if (document.errors.length) throw new Error(document.errors.map((error) => error.message).join('\n'))
  const api = document.toJSON()
  requireChinese(api.info?.title, 'info.title')
  requireChinese(api.info?.description, 'info.description')
  for (const [index, tag] of (api.tags ?? []).entries()) {
    requireChinese(tag.name, `tags[${index}].name`)
    requireChinese(tag.description, `tags[${index}].description`)
  }
  for (const [url, item] of Object.entries(api.paths ?? {})) {
    checkParameters(item.parameters, `${url}.parameters`)
    for (const [method, operation] of Object.entries(item)) {
      if (!methods.has(method)) continue
      operationCount++
      const location = `${method.toUpperCase()} ${url}`
      requireChinese(operation.summary, `${location}.summary`)
      requireChinese(operation.description, `${location}.description`)
      checkParameters(operation.parameters, `${location}.parameters`)
      if (operation.requestBody && !operation.requestBody.$ref) {
        requireChinese(operation.requestBody.description, `${location}.requestBody.description`)
      }
    }
  }
  for (const [name, parameter] of Object.entries(api.components?.parameters ?? {})) {
    if (!parameter.$ref) requireChinese(parameter.description, `components.parameters.${name}.description`)
  }
  const schemas = api.components?.schemas ?? {}
  for (const [name, schema] of Object.entries(schemas)) {
    requireChinese(schema.title, `components.schemas.${name}.title`)
    requireChinese(schema.description, `components.schemas.${name}.description`)
  }
  inspect(api)
  if (errors.size) {
    console.error(`接口文档中文检查失败：\n${[...errors].join('\n')}`)
    process.exitCode = 1
  } else {
    console.log(`接口文档中文检查通过：${operationCount} 个接口、${Object.keys(schemas).length} 个模型、${fieldCount} 个字段。`)
  }
} catch (error) {
  console.error(`无法检查接口文档：${error.message}`)
  process.exitCode = 1
}
