# frozen_string_literal: true

# Copyright 2026 The Linux Foundation and OpenSSF
# SPDX-License-Identifier: MIT

require 'json'
require 'net/http'
require 'uri'

# Sends chat messages to a local Ollama server or an OpenAI-compatible API.
class AiAssistantService
  DEFAULT_TIMEOUT = 120
  MAX_RESPONSE = 16 * 1024

  def initialize(provider: nil, model: nil)
    @provider = (provider.presence || ENV.fetch('AI_PROVIDER', 'ollama')).to_s
    @model = model.presence
  end

  def chat(messages)
    @provider == 'openai' ? openai_chat(messages) : ollama_chat(messages)
  end

  private

  def ollama_chat(messages)
    model = @model || ENV.fetch('OLLAMA_MODEL', 'llama3.2')
    base_url = ENV.fetch('OLLAMA_BASE_URL', 'http://127.0.0.1:11434')
    post_json(
      "#{base_url.chomp('/')}/api/chat",
      ollama_payload(model, messages)
    ) do |payload|
      payload.dig('message', 'content')
    end
  end

  def ollama_payload(model, messages)
    {
      model: model,
      messages: messages,
      stream: false,
      options: { num_ctx: 8192 }
    }
  end

  def openai_chat(messages)
    model = @model || ENV.fetch('OPENAI_MODEL', 'gpt-4o-mini')
    base_url = ENV.fetch('OPENAI_API_BASE', 'https://api.openai.com/v1')
    api_key = ENV['OPENAI_API_KEY'].to_s
    raise StandardError, 'OPENAI_API_KEY is not configured' if api_key.empty?

    post_json(
      "#{base_url.chomp('/')}/chat/completions",
      { model: model, messages: messages },
      'Authorization' => "Bearer #{api_key}"
    ) do |payload|
      payload.dig('choices', 0, 'message', 'content')
    end
  end

  def post_json(url, body, headers = {})
    uri = URI(url)
    request = build_request(uri, body, headers)
    response = with_http(uri) { |http| http.request(request) }
    ensure_http_success(response)
    content = response_content(response) { |payload| yield(payload) }
    raise StandardError, 'AI provider returned no response content' if content.blank?

    content.byteslice(0, MAX_RESPONSE)
  rescue JSON::ParserError, Errno::ECONNREFUSED, Errno::EHOSTUNREACH,
         SocketError, Net::OpenTimeout, Net::ReadTimeout => e
    raise StandardError, provider_error_message(e)
  end

  def ensure_http_success(response)
    return if response.is_a?(Net::HTTPSuccess)

    raise StandardError, "AI provider returned HTTP #{response.code}"
  end

  def provider_error_message(error)
    return 'AI provider returned invalid JSON' if error.is_a?(JSON::ParserError)
    return 'AI provider timed out' if error.is_a?(Net::OpenTimeout) || error.is_a?(Net::ReadTimeout)

    'AI provider is unavailable'
  end

  def build_request(uri, body, headers)
    request = Net::HTTP::Post.new(uri)
    request['Content-Type'] = 'application/json'
    headers.each { |name, value| request[name] = value }
    request.body = JSON.generate(body)
    request
  end

  def response_content(response)
    payload = JSON.parse(response.body)
    content = yield(payload)
    content
  end

  def with_http(uri)
    http = Net::HTTP.new(uri.host, uri.port)
    http.use_ssl = uri.scheme == 'https'
    http.open_timeout = DEFAULT_TIMEOUT
    http.read_timeout = DEFAULT_TIMEOUT
    yield(http)
  end
end
