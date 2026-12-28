# frozen_string_literal: true

# Copyright 2026 The Linux Foundation and OpenSSF
# SPDX-License-Identifier: MIT

# Personal AI chat page and provider endpoint.
class AssistantController < ApplicationController
  include SessionsHelper

  CHAT_ROLES = %w[user assistant].freeze

  before_action :require_assistant_login

  def show; end

  def chat
    message = params[:message].to_s.strip
    validation_error = validate_chat_request(message)
    return render json: { error: validation_error }, status: :unprocessable_content if validation_error

    provider = params[:provider].to_s
    return render json: { error: 'Invalid provider' }, status: :unprocessable_content if %w[ollama openai].exclude?(provider)

    render_assistant_response(message, provider)
  rescue StandardError => e
    render json: { error: e.message }, status: :bad_gateway
  end

  private

  def render_assistant_response(message, provider)
    messages = chat_messages(message)
    response = AiAssistantService.new(provider: provider, model: params[:model]).chat(messages)
    render json: { response: response }
  end

  def validate_chat_request(message)
    return 'Message is required' if message.blank?
    return 'Message is too long' if message.length > 8_192

    nil
  end

  def chat_messages(message)
    history = params[:history]
    history = history.last(20) if history.is_a?(Array)
    messages = Array(history).filter_map { |item| chat_history_item(item) }
    messages << { role: 'user', content: message }
  end

  def chat_history_item(item)
    role = item[:role].to_s
    content = item[:content].to_s.strip
    { role: role, content: content } if CHAT_ROLES.include?(role) && content.present?
  end

  def require_assistant_login
    return if logged_in?

    redirect_to login_path(locale: I18n.locale)
  end
end
